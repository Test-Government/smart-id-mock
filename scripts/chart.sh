#!/bin/sh
# The chart's part of the gate (scripts/ci.sh): helm/smart-id-mock is linted, rendered,
# validated against the Kubernetes API, unit-tested and compared with the mock it deploys.
# No cluster. kubeconform downloads the API schemas of the two pinned Kubernetes versions on
# its first run and keeps them under build/chart/.
set -eu
cd "$(dirname "$0")/.."

chart=helm/smart-id-mock
# The oldest Kubernetes the chart claims (kubeVersion in Chart.yaml) and a current one.
kube_versions="1.25.0 1.35.0"
# What the gates render. A file missing from this list, or one too many in ci/, is an error.
variants="default all-on minimal mirror"

# helm-unittest is a Helm plugin, installed by devbox next to the other packages.
HELM_PLUGINS="${DEVBOX_PACKAGES_DIR:?run this through devbox: devbox run ci}"
export HELM_PLUGINS

step() {
    printf '\n== chart: %s\n' "$*"
}

fail() {
    printf 'chart: %s\n' "$*" >&2
    exit 1
}

# The first value of a top-level "key: value" line of a YAML file, without quotes.
yaml_value() {
    sed -n "s/^$2: *\"\{0,1\}\([^\"]*\)\"\{0,1\} *\$/\1/p" "$1" | head -n 1
}

step "version and appVersion are the mock's version"
gradle_version=$(sed -n 's/^version = "\([^"]*\)"$/\1/p' build.gradle.kts)
chart_version=$(yaml_value "$chart/Chart.yaml" version)
app_version=$(yaml_value "$chart/Chart.yaml" appVersion)
[ -n "$gradle_version" ] || fail "no version found in build.gradle.kts"
[ "$chart_version" = "$gradle_version" ] \
    || fail "Chart.yaml version is '$chart_version', build.gradle.kts has '$gradle_version': they change together"
[ "$app_version" = "$gradle_version" ] \
    || fail "Chart.yaml appVersion is '$app_version', build.gradle.kts has '$gradle_version': they change together"
printf '%s\n' "$gradle_version"

step "Chart.yaml says what the chart is, how far it is supported and where it comes from"
# What neither helm lint nor ct lint asks for. The description has to say that there is no
# support; the lists have to have an entry.
mkdir -p build/chart
helm show chart "$chart" > build/chart/chart.yaml
tr -s '\n ' '  ' < build/chart/chart.yaml | grep -Eq 'description: .*[Nn]o support promise' \
    || fail "Chart.yaml: the description does not say how far the chart is supported (\"no support promise\")"
grep -Eq '^kubeVersion: .*[0-9]' build/chart/chart.yaml || fail "Chart.yaml names no lowest Kubernetes version (kubeVersion)"
grep -Eq '^home: https://' build/chart/chart.yaml || fail "Chart.yaml has no home address"
for list in keywords sources; do
    entries=$(awk -v list="$list:" '$0 == list { inside = 1; next } inside && /^- ./ { count++; next } { inside = 0 } END { print count + 0 }' build/chart/chart.yaml)
    [ "$entries" -ge 1 ] || fail "Chart.yaml has no entry under $list"
    printf '%s: %s\n' "$list" "$entries"
done
grep -E '^(kubeVersion|home): ' build/chart/chart.yaml

step "the default user is the image's"
image_user=$(sed -n 's/^USER \([0-9]*\):\([0-9]*\)$/\1 \2/p' Dockerfile)
values_user=$(sed -n 's/^  runAsUser: \([0-9]*\)$/\1/p' "$chart/values.yaml")
values_group=$(sed -n 's/^  runAsGroup: \([0-9]*\)$/\1/p' "$chart/values.yaml")
[ -n "$image_user" ] || fail "the Dockerfile has no numeric USER uid:gid"
[ "$values_user $values_group" = "$image_user" ] \
    || fail "values.yaml runs as '$values_user $values_group', the Dockerfile says USER '$image_user'"
printf '%s\n' "$image_user"

step "the chart's port and paths are the mock's"
# The container port, the probes' path and the two addresses of the helm test pod, each against
# the line of the mock or of the image that decides it.
grep -q '^EXPOSE 8080$' Dockerfile || fail "the Dockerfile does not expose 8080"
[ "$(awk '/define "smart-id-mock.containerPort"/ { getline; print; exit }' "$chart/templates/_helpers.tpl")" = 8080 ] \
    || fail "templates/_helpers.tpl does not take the container port to be 8080"
grep -q 'http://127.0.0.1:8080/health' Dockerfile || fail "the Dockerfile's HEALTHCHECK is not /health on 8080"
grep -q '^  path: /health$' "$chart/values.yaml" || fail "values.yaml does not probe /health"
grep -q '"/health"' src/main/java/ee/testgov/smartidmock/Application.java || fail "Application.java has no /health route"
grep -q '"/openapi.json"' "$chart/templates/tests/test-connection.yaml" || fail "the helm test pod does not ask for /openapi.json"
grep -rq '/openapi.json' src/main/java/ee/testgov/smartidmock/Application.java || fail "Application.java does not serve /openapi.json"
base_path=$(sed -n 's/.*V3_BASE_PATH = "\([^"]*\)";.*/\1/p' src/main/java/ee/testgov/smartidmock/config/MockConfig.java)
[ -n "$base_path" ] || fail "no V3_BASE_PATH found in MockConfig.java"
grep -qF "{{ .Values.service.port }}$base_path" "$chart/templates/NOTES.txt" \
    || fail "the install notes do not print the mock's base path $base_path"
printf '8080, /health, /openapi.json, %s\n' "$base_path"

step "the node image of the e2e cluster is written for the kind in devbox.lock"
# e2e/kind-cluster.yaml pins a node image and says which kind release it is the default of. kind
# comes from devbox.lock, and nothing but this keeps the two together.
kind_locked=$(jq --raw-output '.packages["kind@latest"].version // ""' devbox.lock)
kind_pinned=$(sed -n 's/^# kind-version: \([0-9.]*\)$/\1/p' e2e/kind-cluster.yaml)
[ -n "$kind_locked" ] || fail "devbox.lock has no version of kind"
[ "$kind_pinned" = "$kind_locked" ] \
    || fail "devbox.lock has kind $kind_locked, e2e/kind-cluster.yaml pins the node image of kind '$kind_pinned': take the image kind's release notes name for $kind_locked and change both lines there"
grep -Eq '^    image: kindest/node:v[0-9.]+@sha256:[a-f0-9]{64}$' e2e/kind-cluster.yaml \
    || fail "e2e/kind-cluster.yaml does not pin the node image by tag and digest"
printf 'kind %s\n' "$kind_locked"

step "ci/ holds the gate's overlays and nothing else"
expected=$(for v in $variants; do printf '%s\n' "$chart/ci/$v-values.yaml"; done | sort)
found=$(find "$chart/ci" -type f ! -name ct.yaml | sort)
[ "$found" = "$expected" ] \
    || fail "ci/ must hold exactly ct.yaml and one <name>-values.yaml for each of: $variants. Found: $found"
stray=$(find "$chart" -maxdepth 1 -type f -name 'values*.yaml' ! -name values.yaml)
[ -z "$stray" ] || fail "a values file of a deployment does not belong in the chart: $stray"
printf '%s\n' "$found"

for kube in $kube_versions; do
    for variant in $variants; do
        values="$chart/ci/$variant-values.yaml"
        step "helm lint --strict, $variant, Kubernetes $kube"
        helm lint --strict --quiet --kube-version "$kube" -f "$values" "$chart"
    done
done

step "the defaults alone are refused for want of pki.baseUrl"
if refusal=$(helm template refused "$chart" 2>&1); then
    fail "the chart rendered without pki.baseUrl"
fi
case "$refusal" in
    *"pki.baseUrl is required"*) printf 'refused, as it must be\n' ;;
    *) fail "the chart failed without pki.baseUrl, but not with its own message: $refusal" ;;
esac

mkdir -p build/chart/schemas
: > build/chart/kinds.txt
: > build/chart/kinds-all-on.txt
for kube in $kube_versions; do
    for variant in $variants; do
        step "helm template | kubeconform -strict, $variant, Kubernetes $kube"
        helm template gate "$chart" --namespace gate --kube-version "$kube" -f "$chart/ci/$variant-values.yaml" \
            > build/chart/rendered.yaml
        # A ServiceMonitor is no part of the Kubernetes API, so there is no schema to hold it
        # against here: its form is the unit tests' (tests/servicemonitor_test.yaml).
        kubeconform -strict -summary -skip ServiceMonitor -kubernetes-version "$kube" -cache build/chart/schemas build/chart/rendered.yaml
        if [ "$variant" = all-on ]; then
            sed -n 's/^kind: //p' build/chart/rendered.yaml >> build/chart/kinds-all-on.txt
        else
            sed -n 's/^kind: //p' build/chart/rendered.yaml >> build/chart/kinds.txt
        fi
    done
done

step "the chart renders a Deployment, a Service, a ServiceAccount, the helm test Pod and no other kind"
# Every variant but all-on taken together. A Secret, a ConfigMap or an object of a custom resource type
# fails here until this line names it, and the chart's README with it.
kinds=$(sort -u build/chart/kinds.txt | tr '\n' ' ')
[ "$kinds" = "Deployment Pod Service ServiceAccount " ] \
    || fail "the variants render the kinds '$kinds', not 'Deployment Pod Service ServiceAccount '"
printf '%s\n' "$kinds"

step "with everything switched on a ServiceMonitor is the one kind more"
# The only object of a custom resource type the chart has, and only behind its switch.
kinds=$(sort -u build/chart/kinds-all-on.txt | tr '\n' ' ')
[ "$kinds" = "Deployment Pod Service ServiceAccount ServiceMonitor " ] \
    || fail "the all-on variant renders the kinds '$kinds', not 'Deployment Pod Service ServiceAccount ServiceMonitor '"
printf '%s\n' "$kinds"

step "the chart scrapes the path the mock serves its metrics at"
mock_metrics=$(sed -n 's/.*String PATH = "\([^"]*\)";.*/\1/p' src/main/java/ee/testgov/smartidmock/metrics/MockMetrics.java)
helper_metrics=$(awk '/define "smart-id-mock.metricsPath"/ { getline; print; exit }' "$chart/templates/_helpers.tpl")
[ -n "$mock_metrics" ] || fail "no PATH found in MockMetrics.java"
[ "$helper_metrics" = "$mock_metrics" ] \
    || fail "templates/_helpers.tpl takes the metrics path to be '$helper_metrics', MockMetrics.java has '$mock_metrics'"
printf '%s\n' "$mock_metrics"

step "helm unittest"
helm unittest --strict "$chart"

step "every refusal written in a template has a unit test"
# The opening of a fail call's text (to its first colon or placeholder, 40 characters at most)
# has to stand in a test.
grep -rhoE 'fail \(?(printf )?"[^":%]{1,40}' "$chart/templates" | sed 's/^fail (\{0,1\}\(printf \)\{0,1\}"//' | sort -u \
    > build/chart/refusals.txt
[ -s build/chart/refusals.txt ] || fail "no fail call found in the templates: this check reads nothing"
while IFS= read -r message; do
    grep -rqF -- "$message" "$chart/tests" || fail "no unit test expects the refusal: $message"
    printf 'tested: %s\n' "$message"
done < build/chart/refusals.txt

step "ct lint"
ct lint --config "$chart/ci/ct.yaml" --charts "$chart"

step "the chart's environment is the mock's"
# The variables the default render sets are the variables MockConfig reads, no more and no fewer,
# and their values are the defaults of the README's configuration table (but for the two the
# chart decides: PORT and PKI_BASE_URL are compared by name only).
helm template gate "$chart" -f "$chart/ci/default-values.yaml" --show-only templates/deployment.yaml \
    | awk '$1 == "-" && $2 == "name:" { name = $3 } $1 == "value:" && name != "" { gsub(/"/, "", $2); print name, $2; name = "" }' \
    | sort > build/chart/env-chart.txt
sed -n 's/.*[vV]alue("\([A-Z_]*\)".*/\1/p' src/main/java/ee/testgov/smartidmock/config/MockConfig.java \
    | sort > build/chart/env-mock.txt
[ -s build/chart/env-mock.txt ] || fail "no variable found in MockConfig.java: this check reads nothing"
cut -d' ' -f1 build/chart/env-chart.txt | diff - build/chart/env-mock.txt \
    || fail "the variables the chart sets (<) are not the variables MockConfig reads (>)"
# shellcheck disable=SC2016 # the backticks are the README's, nothing is to expand
sed -n 's/^| `\([A-Z_]*\)` *| `\([^`]*\)` *|.*/\1 \2/p' README.md | sort > build/chart/env-readme.txt
grep -vE '^(PORT|PKI_BASE_URL) ' build/chart/env-chart.txt > build/chart/env-chart-defaults.txt
grep -vE '^(PORT|PKI_BASE_URL) ' build/chart/env-readme.txt | diff build/chart/env-chart-defaults.txt - \
    || fail "the chart's defaults (<) are not the defaults in README.md, Configuration (>)"
cat build/chart/env-chart.txt

step "the package holds the chart and not its tests"
rm -rf build/chart/package
helm package "$chart" --destination build/chart/package > /dev/null
tar -tzf build/chart/package/smart-id-mock-*.tgz | sort > build/chart/package/files.txt
if grep -E '^smart-id-mock/(ci|tests)/|gotmpl' build/chart/package/files.txt; then
    fail "the package contains files .helmignore should keep out"
fi
for file in Chart.yaml values.yaml values.schema.json README.md templates/deployment.yaml templates/service.yaml templates/tests/test-connection.yaml; do
    grep -qx "smart-id-mock/$file" build/chart/package/files.txt || fail "the package lacks $file"
done
cat build/chart/package/files.txt

step "a published chart runs the image it was built with"
# scripts/chart-package.sh with a made-up build and a made-up release: the package's defaults
# render the image by tag and digest, and its README carries the version. Then what it refuses.
made_up=sha256:$(printf '%064d' 0)
rm -rf build/chart/published
chart_sum() { find "$chart" -type f -exec cksum {} + | sort -k 3 | cksum; }
before=$(chart_sum)
sh scripts/chart-package.sh 9.9.9-dev.20260102030405.g0a1b2c3 sha-0a1b2c3 "$made_up" build/chart/published
sh scripts/chart-package.sh 9.9.9 9.9.9 "$made_up" build/chart/published
tar -xzOf build/chart/published/smart-id-mock-9.9.9.tgz smart-id-mock/README.md | grep -q '^Chart version 9\.9\.9, for smart-id-mock 9\.9\.9\. ' \
    || fail "the packaged README does not name the package's version"
for refused in "9.9.9-SNAPSHOT sha-0a1b2c3 $made_up" "9.9.9 sha-0a1b2c3 $made_up" "9.9.9-dev.20260102030405.g0a1b2c3 latest $made_up" "9.9.9 9.9.9 sha256:00"; do
    # shellcheck disable=SC2086 # three arguments on purpose
    if sh scripts/chart-package.sh $refused build/chart/published 2> /dev/null; then
        fail "chart-package.sh accepted: $refused"
    fi
done
[ "$(chart_sum)" = "$before" ] || fail "chart-package.sh changed the chart in the repository"

step "README.md is what helm-docs writes"
helm-docs --chart-search-root helm --log-level warning
git diff --exit-code -- "$chart/README.md" \
    || fail "$chart/README.md is stale: commit what helm-docs wrote"
# A row of the values table (the section "Values") that ends in an empty cell.
if awk '/^## /{ values = ($0 == "## Values") } values && /^\| .* \| *\|$/' "$chart/README.md" | grep .; then
    fail "a value has no description: every key in values.yaml carries a '# --' comment"
fi
git ls-files --error-unmatch "$chart/README.md" > /dev/null || fail "$chart/README.md is not in git"

printf '\n== chart: all checks passed\n'
