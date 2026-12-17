# smart-id-mock

Chart version 0.1.0-SNAPSHOT, for smart-id-mock 0.1.0-SNAPSHOT. Kubernetes >=1.25.0-0.

[smart-id-mock](https://github.com/Test-Government/smart-id-mock), a mock of SK's Smart-ID RP
API v3, on Kubernetes: one Deployment with one pod, a Service and a ServiceAccount. A test tool:
maintained on a best-effort basis, no support promise, never for production.

Licence: MIT, the licence of the repository this chart is part of.

## Before you install

- **A test PKI.** The mock holds no certificate: it fetches them from an
  [ee-eid-test-pki](https://github.com/Test-Government/ee-eid-test-pki) at run time. The chart
  does not deploy that PKI. Run it first and give the chart the address of its management API
  (port 8082) as `pki.baseUrl`. The value is required and has no default: the chart cannot know
  the Service's name, and a wrong guess would show only when the first `OK` flow answers 500.
- **An image.** A chart pulled from the registry runs the image it was published with, by tag
  and digest. A chart from a checkout defaults to
  `ghcr.io/test-government/smart-id-mock:<appVersion>`, and a version that ends in `-SNAPSHOT`
  never has an image: name one with `image.tag` (`sha-<short commit>` for a build of `main`)
  and, better, `image.digest`.

## Install

```sh
helm install sid ./helm/smart-id-mock \
  --set pki.baseUrl=http://eid-test-pki.<namespace>.svc:8082 \
  --set image.tag=sha-<short commit>
```

A relying party in the cluster is then configured with
`http://sid-smart-id-mock.<namespace>.svc:8080/smart-id-rp/v3`. Set `fullnameOverride` to choose
the Service's name. The install notes print the address, and `helm test sid` checks it.

## Configuration

The mock is configured by environment variables, and so is the chart:

| Values | Variables | |
|---|---|---|
| `pki.baseUrl` | `PKI_BASE_URL` | the connection to the test PKI |
| `config.<NAME>` | `RP_UUID`, `RP_NAME`, `COMPLETION_DELAY_MS`, `SESSION_TTL_MINUTES`, `SCHEME_NAME`, `DEVICE_LINK_BASE`, `CALLBACK_TLS_INSECURE` | under the variable's own name, typed by the schema |
| `extraEnv` | any other | Kubernetes `env` entries, as written |
| none | `PORT` | fixed at 8080 inside the pod; `service.port` is the port others call |

- A key under `config` that is not a variable of the mock is refused when the chart is rendered,
  so a misspelt name does not become a setting that is silently ignored. A key set to `null` is
  left out and the mock uses its own default.
- `extraEnv` is for what the chart does not model: `JAVA_TOOL_OPTIONS`, or a variable of a later
  version of the mock. An entry that names a variable from the table is refused: it would stand
  twice in the pod.
- A change of any of these is a change of the pod template: `helm upgrade` replaces the pod.
  `helm rollback` returns to the previous values the same way.
- With `--set`, a value that looks like a number is read as one. Use `--set-string` for a tag or
  a relying party name made of digits: `--set-string image.tag=20261127`.
- The addresses inside a certificate (issuer, CRL, OCSP) are set on the PKI, not here. They have
  to resolve where the relying party validates the certificate.
- The chart renders no Secret and reads none: the mock has no secret setting. `extraEnv` takes a
  `valueFrom.secretKeyRef` should that change.

## Device-link flows

- **`config.DEVICE_LINK_BASE`** is the `deviceLinkBase` the mock answers a device-link session
  with. Its default, `http://localhost:8080/device-link`, is the mock's own and names no address
  of the cluster. The mock does not serve that path and does not read the host of a link that is
  posted to `/mock/device-link`, so the default is enough for a test that only builds the link
  and posts it back. Set it where something follows or compares the link.
- **The same-device callback is a call out of the pod.** For a Web2App or App2App flow that ends
  `OK`, the mock sends a GET to the relying party's callback address, unless the trigger says
  `disableCallbackGetRequest`. That address has to resolve and be reachable from the mock's pod;
  a NetworkPolicy that limits the pod's outgoing traffic has to allow it.
  `config.CALLBACK_TLS_INSECURE: true` skips the TLS verification of that call, for a callback
  address with a certificate the JVM does not trust.

## One pod

The mock keeps its sessions in the memory of the process. This decides three things:

- **`replicaCount` is 1** (or 0 to stop the mock). The schema refuses more: behind a Service, a
  status poll would reach a pod that does not have the session.
- **An upgrade stops the old pod before it starts the next** (`strategy: Recreate`). A rolling
  update would run two pods for a while and fail in the same way, only less visibly.
- **A rollout, a restart or the loss of the node loses every open session**, and until the next
  pod is ready the Service answers nobody. No setting of the chart changes that: a rollout
  without a lost request needs sessions kept outside the pod, which the mock does not have.
  Roll the mock between test runs, not during one.

The mock also keeps each certificate for as long as it runs, and the PKI forgets the
certificates it issued when it restarts. **Restart the mock after the PKI**
(`kubectl rollout restart deployment/<name>`), or it serves certificates the PKI's OCSP
responder does not know.

The outcomes set over `/admin/accounts` are kept in the pod as well and are gone with it.

## Security

- The pods meet the Pod Security "restricted" profile, and no value weakens it: not root (the
  image's own user 65532; `security.runAsUser: null` leaves the id to the cluster), no privilege
  escalation, all capabilities dropped, the runtime's default seccomp profile, a read-only root
  file system with `/tmp` as a size-limited `emptyDir`.
- The ServiceAccount has no role, its token is not mounted, and the namespace's Services are
  not injected as environment variables.
- The pod speaks plain HTTP, and the mock has no authentication: whoever reaches the Service can
  start sessions, trigger them (`/mock/device-link`) and change the outcome of a test account
  (`/admin/…`). TLS, authentication and rate limiting, where wanted, belong to whatever stands in
  front of the Service; the chart has no Ingress and no NetworkPolicy.
- Signing or verifying the image is the cluster's matter; the chart offers `image.digest`.

## Metrics

The mock serves its metrics at `/metrics` of its one port, always, in the Prometheus text
format: request rate and latency by route and status (`http_server_requests_seconds`), the
sessions it holds (`mock_sessions_live`), its requests to the PKI
(`mock_pki_requests_seconds`), and the process and the JVM (`process_cpu_seconds_total`,
`process_resident_memory_bytes`, `jvm_*`). The repository's README, "Metrics", has the table.
The chart has two ways to tell a Prometheus about it, both off by default:

- `metrics.serviceMonitor.enabled: true` renders a ServiceMonitor that selects the mock's
  Service: for a cluster with the Prometheus Operator. Put the labels that Prometheus selects
  its monitors by into `metrics.serviceMonitor.labels`. A cluster without the ServiceMonitor
  type refuses the installation.
- `metrics.podAnnotations.enabled: true` puts `prometheus.io/scrape`, `prometheus.io/port` and
  `prometheus.io/path` on the pod: for a Prometheus that finds its targets by annotations.

Whoever can call the mock can read its metrics: they are on the same port and behind the same
Service, and there is no credential. They hold no document number and no session id.

## Memory

`resources` is empty by default: the mock has not been load-tested, and the chart does not
offer a figure nobody measured. The image sets no heap size, so the JVM sizes its heap by the
pod's memory limit, and by the node's memory when there is no limit. On a shared cluster set
`resources.limits.memory`; the install notes say so as long as it is missing. To size the heap
differently, put `JAVA_TOOL_OPTIONS` into `extraEnv`, for example `-XX:MaxRAMPercentage=75.0`.

## Behind a registry mirror

Only the image's repository changes, and the `helm test` pod follows it:

```yaml
image:
  repository: <mirror>/test-government/smart-id-mock
  digest: sha256:<digest of the build>
  pullSecrets:
    - name: <secret>
```

## Versions

- The chart has no version of its own: `version` and `appVersion` are the mock's version
  (`build.gradle.kts`) and change in the commit that changes the mock's.
- The version in the repository ends in `-SNAPSHOT` between releases. No image has such a tag:
  with the chart from a checkout, name the image.
- Every push to `main` that passes its checks publishes chart `x.y.z-dev.<time>.g<commit>` to
  `oci://ghcr.io/test-government/charts/smart-id-mock`, with image `sha-<commit>` and its digest
  as the defaults. By SemVer it is below `x.y.z`, so `helm` installs it only when the version is
  named or with `--devel`.
- A git tag `vx.y.z` publishes chart `x.y.z` with image `x.y.z` and its digest as the defaults.
- The values are a contract. A key that is renamed or removed is named in the title of the
  pull request that does it and raises the minor version while the version is `0.y.z`, the
  major one after.

## Values

Generated by [helm-docs](https://github.com/norwoodj/helm-docs) from the comments in
`values.yaml`: edit the comments, run `helm-docs --chart-search-root helm`, commit both. The
gate fails when this file is not what helm-docs writes. `values.schema.json` refuses unknown
keys, also under `image`, `pki`, `config`, `service`, `serviceAccount`, `probes`, `security`,
`tmp` and `tests`.

| Key | Type | Default | Description |
|-----|------|---------|-------------|
| affinity | object | `{}` | Affinity of the mock's pod. |
| config.CALLBACK_TLS_INSECURE | bool | `false` | Skip the TLS verification of the same-device callback the mock sends to the relying party: for a callback address with a certificate the mock's JVM does not trust. Test use only. |
| config.COMPLETION_DELAY_MS | int | `1000` | Milliseconds a session takes to complete: from its creation for a notification flow, from `POST /mock/device-link` for a device-link flow. A status poll waits until then. |
| config.DEVICE_LINK_BASE | string | `"http://localhost:8080/device-link"` | The `deviceLinkBase` of a device-link session's answer. The default is the mock's own and names no address of the cluster: set it when a relying party or a test follows the link, for example to `http://<service>.<namespace>.svc:8080/device-link`. |
| config.RP_NAME | string | `"DEMO"` | The relying party name the mock accepts. |
| config.RP_UUID | string | `"00000000-0000-4000-8000-000000000000"` | The relying party UUID the mock accepts. |
| config.SCHEME_NAME | string | `"smart-id-demo"` | The scheme name in the signed authentication payload. A relying party validates it, so it has to be the one its Smart-ID client is configured with. |
| config.SESSION_TTL_MINUTES | int | `5` | Minutes a session is kept in memory. |
| extraEnv | list | `[]` | Further environment variables of the mock's container, as Kubernetes `env` entries (`name` with `value` or `valueFrom`): `JAVA_TOOL_OPTIONS`, or a variable of a later mock that the chart does not know yet. A name the chart sets itself is refused. |
| extraVolumeMounts | list | `[]` | Extra volume mounts of the mock's container. |
| extraVolumes | list | `[]` | Extra volumes of the mock's pod. |
| fullnameOverride | string | `""` | Replaces the whole object name (default: the release name, with the chart name appended unless it already contains it). Set it when other configuration has to name the Service. |
| image.digest | string | `""` | Image digest (`sha256:` and 64 hexadecimal digits). When set, the reference is `repository:tag@digest` and the digest decides what runs. |
| image.pullPolicy | string | `"IfNotPresent"` | When the kubelet pulls the image. |
| image.pullSecrets | list | `[]` | Names of the pull secrets, as `- name: <secret>`. Used by the mock's pod and the `helm test` pod. |
| image.repository | string | `"ghcr.io/test-government/smart-id-mock"` | The mock's image. Behind a registry mirror only this changes. |
| image.tag | string | appVersion | Image tag. Empty means the chart's appVersion: chart `x.y.z` runs image `x.y.z`. A build of `main` has the tag `sha-<short commit>`. `latest` is refused. |
| metrics.podAnnotations.enabled | bool | `false` | Put `prometheus.io/scrape`, `prometheus.io/port` and `prometheus.io/path` on the mock's pod: for a Prometheus that finds its targets by these annotations, where there is no ServiceMonitor type. |
| metrics.serviceMonitor.enabled | bool | `false` | Render a ServiceMonitor (`monitoring.coreos.com/v1`) that selects the mock's Service: for a cluster with the Prometheus Operator. Without that custom resource type in the cluster the installation fails; use `metrics.podAnnotations` there. |
| metrics.serviceMonitor.interval | string | `""` | How often Prometheus scrapes, for example `15s`. Empty: that Prometheus's own interval. |
| metrics.serviceMonitor.labels | object | `{}` | Extra labels of the ServiceMonitor: the ones the Prometheus selects its monitors by, for example `release: <name of the Prometheus release>`. |
| metrics.serviceMonitor.scrapeTimeout | string | `""` | How long one scrape may take, for example `10s`. Empty: that Prometheus's own timeout. |
| nameOverride | string | `""` | Replaces the chart name in object names and labels. |
| nodeSelector | object | `{}` | Node selector of the mock's pod and the `helm test` pod. |
| pki.baseUrl | string | `""` | REQUIRED. The management API of the ee-eid-test-pki the mock gets its certificates and keys from (`PKI_BASE_URL`), for example `http://<pki service>.<namespace>.svc:8082`. There is no default: the chart cannot know the name of that Service, and a wrong guess shows only when the first `OK` flow answers 500. |
| podAnnotations | object | `{}` | Annotations of the mock's pod. |
| podLabels | object | `{}` | Extra labels of the mock's pod and the `helm test` pod. |
| priorityClassName | string | `""` | Priority class of the mock's pod. |
| probes.liveness.enabled | bool | `true` | Restart the container when the mock stops answering. |
| probes.liveness.failureThreshold | int | `3` | Failed attempts before the container is restarted. |
| probes.liveness.periodSeconds | int | `10` | Seconds between attempts. |
| probes.liveness.timeoutSeconds | int | `2` | Seconds one attempt may take. |
| probes.path | string | `"/health"` | The path all three probes call on the container's port. The mock answers it as soon as it listens, with or without the PKI. |
| probes.readiness.enabled | bool | `true` | Take the pod out of the Service while the mock does not answer. |
| probes.readiness.failureThreshold | int | `3` | Failed attempts before the pod is not ready. |
| probes.readiness.periodSeconds | int | `5` | Seconds between attempts. |
| probes.readiness.timeoutSeconds | int | `2` | Seconds one attempt may take. |
| probes.startup.enabled | bool | `true` | Hold the other probes back until the mock answers once. |
| probes.startup.failureThreshold | int | `30` | Attempts before the container is restarted. With `periodSeconds` this is the start-up budget: 60 seconds by default, far more than a JVM needs to open a port; it has not been measured on a loaded node. |
| probes.startup.periodSeconds | int | `2` | Seconds between attempts. |
| probes.startup.timeoutSeconds | int | `2` | Seconds one attempt may take. |
| replicaCount | int | `1` | Number of pods: 1, or 0 to stop the mock. More is refused, because sessions are kept in the memory of the pod that created them. |
| resources | object | `{}` | Requests and limits of the mock's container. Empty by default: the mock has not been load-tested, so the chart has no figure to offer. The JVM sizes its heap by the memory limit, and by the node's memory when there is no limit: set `limits.memory`. |
| security.runAsGroup | int | `65532` | Group id of the process, as `runAsUser`. |
| security.runAsUser | int | `65532` | User id of the process. The default is the image's own user (`USER` in the Dockerfile). `null` leaves the choice to the image or to the cluster. |
| service.annotations | object | `{}` | Annotations of the Service. |
| service.nodePort | string | `nil` | Fixed node port, used only when `type` is `NodePort`; empty lets the cluster choose. |
| service.port | int | `8080` | Port of the Service. The container always listens on 8080. |
| service.type | string | `"ClusterIP"` | Service type. |
| serviceAccount.annotations | object | `{}` | Annotations of the created ServiceAccount. |
| serviceAccount.create | bool | `true` | Create a ServiceAccount for the pod. It has no role and its token is not mounted. |
| serviceAccount.name | string | `""` | Name of the ServiceAccount. Empty: the chart's full name when `create` is true, else `default`. |
| terminationGracePeriodSeconds | int | `30` | Seconds between the stop signal and the kill. |
| tests.enabled | bool | `true` | Render the `helm test` pod: it calls `/health` and `/openapi.json` through the Service. It exists only while `helm test` runs. |
| tests.image.digest | string | `""` | Digest of that image. |
| tests.image.repository | string | `""` | Image of the `helm test` pod; it must contain `wget`. Empty: the mock's own image reference, whole, so that a mirror needs no second image. |
| tests.image.tag | string | `""` | Tag of that image. Required with `repository`, unless `digest` is set. `latest` is refused. |
| tmp.sizeLimit | string | `"64Mi"` | Size limit of the `emptyDir` mounted at `/tmp`, the only writable path. The mock writes no file; the JVM keeps a small performance-data file there. |
| tolerations | list | `[]` | Tolerations of the mock's pod and the `helm test` pod. |
| topologySpreadConstraints | list | `[]` | Topology spread constraints of the mock's pod. |

## Check an installation

```sh
helm test sid                  # a pod that asks the Service for /health and /openapi.json
kubectl port-forward service/sid-smart-id-mock 8080:8080 &
curl http://localhost:8080/health    # {"status":"ok"}
```

The `helm test` pod runs `wget` from the mock's own image, without a shell, so a cluster
behind a mirror needs no second image. `tests.image` names another image that has `wget`.

## Known limits

- **One pod, sessions in memory**: see [One pod](#one-pod). No rollout without lost requests,
  no PodDisruptionBudget, no autoscaling.
- **A chart from a checkout names its own image**: only a published chart has an image behind
  its defaults.
- **Nothing is signed**: no signature, SBOM or provenance comes with the image or the chart.
- **Installed on one kind of cluster.** The gate (`devbox run ci`) lints, renders, validates
  and unit-tests the chart, and compares it with the mock. Its cluster half (`devbox run e2e`,
  the check `e2e / ci` of a pull request) installs it with the PKI's chart on a kind cluster,
  in a namespace that enforces the "restricted" profile: the pod becomes ready, `helm test`
  passes, a notification authentication ends `OK`, an upgrade and a rollback replace the pod.
  A device-link flow and its same-device callback are not tried there, and no other
  Kubernetes distribution is.
- **No metrics.** The mock serves none, so the chart has no ServiceMonitor and no scrape
  annotations.
- **The stop is not graceful.** The mock has no setting for finishing its open requests when
  the pod is told to stop: a status poll that is open then is cut off.
- **The `helm test` pod depends on `wget` in the mock's image**, which is there because the
  image's base has it and the image's health check uses it.
- **No resource defaults**, see [Memory](#memory).
- **No Ingress, NetworkPolicy, TLS, authentication or persistence.** The mock's outgoing
  connections are to the PKI's management API and, for same-device flows, to the relying
  party's callback address.
- **The test PKI is not part of the chart.** It has a chart of its own,
  `oci://ghcr.io/test-government/charts/ee-eid-test-pki`.
