#!/bin/sh
# The cluster half of the gate: `devbox run e2e`. Needs a Docker daemon; kind, kubectl, helm,
# curl, jq and openssl come from devbox.json.
#
# It builds the image from the Dockerfile, creates a kind cluster, installs ee-eid-test-pki in
# it from its published chart (pki_chart_version below, e2e/pki-values.yaml), installs the mock's
# chart into a namespace that enforces the Pod Security "restricted" profile, and then asks the
# mock from outside the pod, through a node port.
#
# The image it builds is for the machine's own platform and is loaded into the node under the
# name smart-id-mock:e2e, which the install is told to run and never to pull.
#
# Not here, and in mobile-id-mock's script: a scan of the image, and the install of a packaged
# chart before it is published (this repository publishes from its workflow, not from a script).
#
#   E2E_KEEP=1      leave the cluster standing at the end, for a look around.
#   E2E_CLUSTER     name of the kind cluster (default sid-e2e); an existing one is replaced.
set -eu
cd "$(dirname "$0")/.."

E2E_KEEP=${E2E_KEEP:-0}
cluster=${E2E_CLUSTER:-sid-e2e}

image=smart-id-mock:e2e
chart=helm/smart-id-mock
# The test PKI: the chart of ee-eid-test-pki, which runs the image of the same commit by tag
# and digest. A newer PKI is a new version here.
pki_chart=oci://ghcr.io/test-government/charts/ee-eid-test-pki
pki_chart_version=0.1.0-dev.20261202132519.g9d69af2
release=sid
namespace=sid
deployment=smart-id-mock
# Published on loopback by e2e/kind-cluster.yaml.
sid=http://127.0.0.1:18080
pki_http=http://127.0.0.1:18083
v3=$sid/smart-id-rp/v3

# Two of the mock's own accounts (GET /admin/accounts lists them).
ok_account=PNOEE-40404040009-MOCK-Q
refused_account=PNOEE-30403039917-MOCK-Q
issuer='EID-Q 2024E'

work=$(mktemp -d)
# The cluster's credentials stay in a file of this run and out of the user's own kubeconfig.
KUBECONFIG=$work/kubeconfig
export KUBECONFIG

step() {
    printf '\n== e2e: %s\n' "$*"
}

fail() {
    printf 'e2e: FAILED: %s\n' "$*" >&2
    exit 1
}

# What a person needs to see when a step failed, then the teardown.
finish() {
    code=$?
    trap - EXIT
    if [ "$code" -ne 0 ] && [ -s "$KUBECONFIG" ]; then
        printf '\n== e2e: state of the cluster at the failure\n'
        kubectl get pods,services,events --all-namespaces || true
        kubectl --namespace "$namespace" describe pods || true
        kubectl --namespace "$namespace" logs --all-containers --prefix --tail 200 \
            --selector app.kubernetes.io/name=smart-id-mock || true
        kubectl --namespace pki logs --tail 100 deployment/eid-test-pki || true
    fi
    if [ "$E2E_KEEP" = 1 ]; then
        printf '\ne2e: the cluster %s is left standing: kind delete cluster --name %s\n' "$cluster" "$cluster"
        printf 'e2e: its kubeconfig: %s\n' "$KUBECONFIG"
    else
        kind delete cluster --name "$cluster" > /dev/null 2>&1 || true
        rm -rf "$work"
    fi
    exit "$code"
}
trap finish EXIT

# --- asking the mock ---------------------------------------------------------------------

# request METHOD URL [BODY]: the status goes to $status, the body to $work/body.
request() {
    if [ $# -ge 3 ]; then
        status=$(curl --silent --show-error --max-time 120 --output "$work/body" --write-out '%{http_code}' \
            --request "$1" --header 'Content-Type: application/json' --data "$3" "$2") || status=000
    else
        status=$(curl --silent --show-error --max-time 120 --output "$work/body" --write-out '%{http_code}' \
            --request "$1" "$2") || status=000
    fi
}

expect_status() {
    [ "$status" = "$1" ] || fail "$2: HTTP $status, expected $1: $(cat "$work/body" 2> /dev/null || true)"
}

# expect_member JQ-PATH VALUE WHAT: a member of the JSON body.
expect_member() {
    actual=$(jq --raw-output "$1" "$work/body")
    [ "$actual" = "$2" ] || fail "$3: $1 is '$actual', expected '$2': $(cat "$work/body")"
}

# The relying party the pod was given, read from the Deployment.
env_of() {
    kubectl --namespace "$namespace" get deployment "$deployment" \
        --output "jsonpath={.spec.template.spec.containers[0].env[?(@.name==\"$1\")].value}"
}

relying_party() {
    printf '{"relyingPartyUUID":"%s","relyingPartyName":"%s"}' "$(env_of RP_UUID)" "$(env_of RP_NAME)"
}

# start_authentication ACCOUNT: a notification authentication, its id goes to $session.
start_authentication() {
    request POST "$v3/authentication/notification/document/$1" "$(relying_party)"
    expect_status 200 "authentication of $1"
    session=$(jq --raw-output '.sessionID' "$work/body")
    [ -n "$session" ] && [ "$session" != null ] || fail "authentication of $1 answered no sessionID: $(cat "$work/body")"
}

# authentication_result ACCOUNT RESULT: an authentication of an account completes with a result.
authentication_result() {
    start_authentication "$1"
    request GET "$v3/session/$session?timeoutMs=20000"
    expect_status 200 "status of the authentication of $1"
    expect_member .state COMPLETE "status of the authentication of $1"
    expect_member .result.endResult "$2" "status of the authentication of $1"
    printf 'authentication of %s: %s\n' "$1" "$2"
}

health() {
    request GET "$sid/health"
    expect_status 200 "/health"
    expect_member .status ok "/health"
}

# One pod, ready, never restarted, the process not root and the root file system read-only.
pod_is_sound() {
    pods=$(kubectl --namespace "$namespace" get pods --selector app.kubernetes.io/name=smart-id-mock \
        --field-selector status.phase=Running --output json)
    [ "$(printf '%s' "$pods" | jq '.items | length')" = 1 ] || fail "$1: not exactly one running pod"
    [ "$(printf '%s' "$pods" | jq --raw-output '.items[0].status.containerStatuses[0].ready')" = true ] \
        || fail "$1: the pod is not ready"
    [ "$(printf '%s' "$pods" | jq '.items[0].status.containerStatuses[0].restartCount')" = 0 ] \
        || fail "$1: the container was restarted"
    [ "$(printf '%s' "$pods" | jq '.items[0].spec.containers[0].securityContext.readOnlyRootFilesystem')" = true ] \
        || fail "$1: the root file system is not read-only"
    uid=$(kubectl --namespace "$namespace" exec "deployment/$deployment" -- id -u)
    [ "$uid" = 65532 ] || fail "$1: the process runs as uid $uid, not 65532"
    printf 'one pod, ready, 0 restarts, uid %s, read-only root\n' "$uid"
}

# --- the cluster -------------------------------------------------------------------------

step "preflight"
for tool in docker kind kubectl helm curl jq openssl; do
    command -v "$tool" > /dev/null || fail "$tool is not on the PATH (docker is the machine's, the rest is devbox's)"
done
docker info > /dev/null || fail "no Docker daemon answers: this half of the gate cannot run here"

step "build the image from the Dockerfile"
docker build --tag "$image" .

step "create the kind cluster $cluster"
kind delete cluster --name "$cluster" > /dev/null 2>&1 || true
kind create cluster --name "$cluster" --config e2e/kind-cluster.yaml --wait 180s
kind load docker-image "$image" --name "$cluster"

step "the namespaces and the test PKI"
kubectl apply --filename e2e/namespaces.yaml
helm install pki "$pki_chart" --version "$pki_chart_version" --namespace pki \
    --values e2e/pki-values.yaml --wait --timeout 300s
kubectl --namespace pki rollout status deployment/eid-test-pki --timeout 300s
printf 'the test PKI runs %s\n' "$(kubectl --namespace pki get deployment eid-test-pki \
    --output 'jsonpath={.spec.template.spec.containers[0].image}')"

step "the namespace refuses a pod that breaks the restricted profile"
# The control for what follows: the mock's pod and the helm test pod are created in this
# namespace, so each of them passed this admission. A namespace that enforced nothing would
# let everything through. Nothing is created: the API server is asked what it would do.
if kubectl --namespace "$namespace" run pod-security-control --image example.invalid/none:0 --restart Never \
    --privileged --dry-run=server > "$work/control.out" 2>&1; then
    cat "$work/control.out" >&2
    fail "the namespace $namespace admitted a privileged pod: it does not enforce the restricted profile"
fi
grep -q 'violates PodSecurity "restricted' "$work/control.out" \
    || { cat "$work/control.out" >&2; fail "the privileged pod was refused, but not by the restricted profile"; }
grep 'violates PodSecurity' "$work/control.out"

step "helm install --wait into that namespace"
# A pod that breaks the profile is not created there, so the install would not become ready.
helm install "$release" "$chart" --namespace "$namespace" --values e2e/values.yaml \
    --set "image.repository=${image%:*}" --set "image.tag=${image#*:}" --set image.pullPolicy=Never \
    --wait --timeout 180s
printf 'the pod runs %s\n' "$(kubectl --namespace "$namespace" get deployment "$deployment" \
    --output 'jsonpath={.spec.template.spec.containers[0].image}')"
pod_is_sound "after the install"

step "helm test"
helm test "$release" --namespace "$namespace" --logs --timeout 120s

# --- from outside the pod ----------------------------------------------------------------

step "/health, /openapi.json and /admin/accounts"
health
request GET "$sid/openapi.json"
expect_status 200 "/openapi.json"
[ "$(jq '[.paths | keys[] | select(startswith("/smart-id-rp/v3/"))] | length > 0' "$work/body")" = true ] \
    || fail "/openapi.json describes no path under /smart-id-rp/v3/"
request GET "$sid/admin/accounts"
expect_status 200 "/admin/accounts"
printf '/health, /openapi.json, /admin/accounts\n'

step "an account that refuses, and requests that are refused"
authentication_result "$refused_account" USER_REFUSED
request GET "$v3/session/00000000-0000-0000-0000-000000000000"
expect_status 404 "an unknown session"
request POST "$v3/authentication/notification/document/$refused_account" \
    '{"relyingPartyUUID":"11111111-1111-4111-8111-111111111111","relyingPartyName":"DEMO"}'
case $status in
    4*) printf 'another relying party: HTTP %s\n' "$status" ;;
    *) fail "another relying party: HTTP $status, expected a 4xx: $(cat "$work/body")" ;;
esac

step "an OK account: its certificate is the test PKI's"
request POST "$v3/signature/certificate/$ok_account" "$(relying_party)"
expect_status 200 "certificate of $ok_account"
expect_member .state OK "certificate of $ok_account"
jq --raw-output '.cert.value' "$work/body" | base64 --decode > "$work/leaf.der"
openssl x509 -inform DER -in "$work/leaf.der" -out "$work/leaf.pem"
openssl x509 -in "$work/leaf.pem" -noout -issuer -nameopt utf8 | grep -F "$issuer" \
    || fail "the certificate of $ok_account is not issued by $issuer"
# The chain: the leaf under the PKI's issuing CAs, under a root the PKI publishes.
curl --silent --show-error --fail --output "$work/roots.pem" "$pki_http/trust/community-roots.pem"
curl --silent --show-error --fail --output "$work/cas.pem" "$pki_http/trust/community-cas.pem"
openssl verify -CAfile "$work/roots.pem" -untrusted "$work/cas.pem" "$work/leaf.pem"
authentication_result "$ok_account" OK
[ "$(jq --raw-output '(.cert.value | length > 0) and (.signature.value | length > 0)' "$work/body")" = true ] \
    || fail "the OK authentication has no certificate or no signature"

# --- upgrade and rollback ----------------------------------------------------------------

step "helm upgrade, then helm rollback"
# Revision 2 changes one setting, revision 3 is revision 1 again. Each replaces the pod
# (Recreate), and with the pod go its sessions.
start_authentication "$refused_account"
before=$session
helm upgrade "$release" "$chart" --namespace "$namespace" --values e2e/values.yaml \
    --set "image.repository=${image%:*}" --set "image.tag=${image#*:}" --set image.pullPolicy=Never \
    --set config.COMPLETION_DELAY_MS=0 --wait --timeout 180s
[ "$(helm status "$release" --namespace "$namespace" --output json | jq '.version')" = 2 ] || fail "the upgrade is not revision 2"
pod_is_sound "after the upgrade"
health
request GET "$v3/session/$before?timeoutMs=1000"
expect_status 404 "a session from before the upgrade"
[ "$(env_of COMPLETION_DELAY_MS)" = 0 ] || fail "after the upgrade COMPLETION_DELAY_MS is '$(env_of COMPLETION_DELAY_MS)', not 0"
authentication_result "$refused_account" USER_REFUSED

helm rollback "$release" 1 --namespace "$namespace" --wait --timeout 180s
[ "$(helm status "$release" --namespace "$namespace" --output json | jq '.version')" = 3 ] || fail "the rollback is not revision 3"
pod_is_sound "after the rollback"
health
[ "$(env_of COMPLETION_DELAY_MS)" = 1000 ] || fail "after the rollback COMPLETION_DELAY_MS is '$(env_of COMPLETION_DELAY_MS)', not 1000"
authentication_result "$refused_account" USER_REFUSED

# --- metrics -----------------------------------------------------------------------------

step "/metrics has counted what this pod was asked, and the pod is marked for a scrape"
# The pod is the rollback's: the counts are its own.
request GET "$sid/metrics"
expect_status 200 "/metrics"
for series in \
    'http_server_requests_seconds_count\{method="GET",status="200",uri="/smart-id-rp/v3/session/\{sessionId\}"\} [1-9]' \
    'http_server_requests_seconds_bucket\{method="GET",status="200",uri="/health",le="\+Inf"\} [1-9]' \
    'mock_pki_requests_seconds_count\{operation="fetch",outcome="success"\} ' \
    'mock_sessions_live [1-9]' \
    'process_cpu_seconds_total [0-9]' \
    'process_resident_memory_bytes [1-9]' \
    'jvm_memory_used_bytes\{'; do
    grep -Eq "^$series" "$work/body" || { cat "$work/body" >&2; fail "/metrics has no sample $series"; }
    printf 'found: %s\n' "$series"
done
if grep -F 'uri="/metrics"' "$work/body"; then
    fail "the scrape is counted as a request of the mock"
fi
if grep -F "$refused_account" "$work/body"; then
    fail "a document number is in a label"
fi
annotations=$(kubectl --namespace "$namespace" get pods --selector app.kubernetes.io/name=smart-id-mock \
    --output 'jsonpath={.items[0].metadata.annotations}')
[ "$(printf '%s' "$annotations" | jq --raw-output '."prometheus.io/scrape" + " " + ."prometheus.io/port" + " " + ."prometheus.io/path"')" = "true 8080 /metrics" ] \
    || fail "the pod's scrape annotations are not true, 8080 and /metrics: $annotations"

printf '\n== e2e: all checks passed\n'
