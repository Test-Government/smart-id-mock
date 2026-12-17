{{/*
Expand the name of the chart.
*/}}
{{- define "smart-id-mock.name" -}}
{{- default .Chart.Name .Values.nameOverride | trunc 63 | trimSuffix "-" }}
{{- end }}

{{/*
Fully qualified name: the release name when it contains the chart name, else <release>-<chart>.
*/}}
{{- define "smart-id-mock.fullname" -}}
{{- if .Values.fullnameOverride }}
{{- .Values.fullnameOverride | trunc 63 | trimSuffix "-" }}
{{- else }}
{{- $name := default .Chart.Name .Values.nameOverride }}
{{- if contains $name .Release.Name }}
{{- .Release.Name | trunc 63 | trimSuffix "-" }}
{{- else }}
{{- printf "%s-%s" .Release.Name $name | trunc 63 | trimSuffix "-" }}
{{- end }}
{{- end }}
{{- end }}

{{/*
Selector labels.
*/}}
{{- define "smart-id-mock.selectorLabels" -}}
app.kubernetes.io/name: {{ include "smart-id-mock.name" . }}
app.kubernetes.io/instance: {{ .Release.Name }}
{{- end }}

{{/*
Common labels.
*/}}
{{- define "smart-id-mock.labels" -}}
helm.sh/chart: {{ printf "%s-%s" .Chart.Name .Chart.Version | replace "+" "_" | trunc 63 | trimSuffix "-" }}
{{ include "smart-id-mock.selectorLabels" . }}
app.kubernetes.io/version: {{ .Chart.AppVersion | quote }}
app.kubernetes.io/managed-by: {{ .Release.Service }}
{{- end }}

{{/*
Labels of the helm test pod. Its name label is its own and it has none of the selector labels
as a pair: the Service never selects it, and a query for the mock's pods by
app.kubernetes.io/name does not find it.
*/}}
{{- define "smart-id-mock.testLabels" -}}
helm.sh/chart: {{ printf "%s-%s" .Chart.Name .Chart.Version | replace "+" "_" | trunc 63 | trimSuffix "-" }}
app.kubernetes.io/name: {{ printf "%s-test" (include "smart-id-mock.name" . | trunc 58 | trimSuffix "-") }}
app.kubernetes.io/instance: {{ .Release.Name }}
app.kubernetes.io/component: test
app.kubernetes.io/version: {{ .Chart.AppVersion | quote }}
app.kubernetes.io/managed-by: {{ .Release.Service }}
{{- end }}

{{/*
Name of the ServiceAccount the pods run as.
*/}}
{{- define "smart-id-mock.serviceAccountName" -}}
{{- if .Values.serviceAccount.create }}
{{- default (include "smart-id-mock.fullname" .) .Values.serviceAccount.name }}
{{- else }}
{{- default "default" .Values.serviceAccount.name }}
{{- end }}
{{- end }}

{{/*
The mock's image reference: repository:tag[@digest], the tag being the appVersion when empty.
*/}}
{{- define "smart-id-mock.image" -}}
{{- $tag := .Values.image.tag | default .Chart.AppVersion -}}
{{- .Values.image.repository }}:{{ $tag }}{{ with .Values.image.digest }}@{{ . }}{{ end }}
{{- end }}

{{/*
The image of the helm test pod: the mock's own reference unless tests.image names another, which
then needs a tag or a digest of its own. No tag is ever guessed.
*/}}
{{- define "smart-id-mock.testImage" -}}
{{- $image := .Values.tests.image -}}
{{- if $image.repository -}}
{{- if not (or $image.tag $image.digest) -}}
{{- fail "tests.image.tag or tests.image.digest is required when tests.image.repository is set: the chart never falls back to a floating tag. Set one of them, or empty tests.image.repository to use the mock's own image." -}}
{{- end -}}
{{- $image.repository }}{{ with $image.tag }}:{{ . }}{{ end }}{{ with $image.digest }}@{{ . }}{{ end }}
{{- else -}}
{{- if or $image.tag $image.digest -}}
{{- fail "tests.image.tag and tests.image.digest are read only together with tests.image.repository. Set tests.image.repository, or use image.tag and image.digest: the helm test pod follows the mock's image." -}}
{{- end -}}
{{- include "smart-id-mock.image" . -}}
{{- end -}}
{{- end }}

{{/*
PKI_BASE_URL. Required, and refused when missing: no Service name is guessed.
*/}}
{{- define "smart-id-mock.pkiBaseUrl" -}}
{{- if not .Values.pki.baseUrl -}}
{{- fail "pki.baseUrl is required: the management API of the ee-eid-test-pki the mock gets its certificates from, for example --set pki.baseUrl=http://<pki service>.<namespace>.svc:8082. The chart has no default for it." -}}
{{- end -}}
{{- .Values.pki.baseUrl -}}
{{- end }}

{{/*
A value as the text of an environment variable. A whole number from a values file arrives as a
float and would print as 1e+06.
*/}}
{{- define "smart-id-mock.envValue" -}}
{{- if kindIs "float64" . -}}
{{- int64 . -}}
{{- else -}}
{{- . -}}
{{- end -}}
{{- end }}

{{/*
The port the container listens on (PORT). Fixed: the Service port is the one to change.
*/}}
{{- define "smart-id-mock.containerPort" -}}
8080
{{- end }}

{{/*
The path of the mock's metrics (MockMetrics.PATH). Fixed, like the port.
*/}}
{{- define "smart-id-mock.metricsPath" -}}
/metrics
{{- end }}

{{/*
The annotations of the mock's pod: podAnnotations and, with metrics.podAnnotations.enabled, the
three a Prometheus without ServiceMonitors finds its targets by. Those three are then the chart's.
*/}}
{{- define "smart-id-mock.podAnnotations" -}}
{{- $annotations := dict -}}
{{- if .Values.metrics.podAnnotations.enabled -}}
{{- range $key := list "prometheus.io/scrape" "prometheus.io/port" "prometheus.io/path" -}}
{{- if hasKey $.Values.podAnnotations $key -}}
{{- fail (printf "podAnnotations must not set %s while metrics.podAnnotations.enabled is true: the chart sets that annotation itself. Remove it from podAnnotations, or switch metrics.podAnnotations.enabled off and keep your own three." $key) -}}
{{- end -}}
{{- end -}}
{{- $_ := set $annotations "prometheus.io/scrape" "true" -}}
{{- $_ := set $annotations "prometheus.io/port" (include "smart-id-mock.containerPort" .) -}}
{{- $_ := set $annotations "prometheus.io/path" (include "smart-id-mock.metricsPath" .) -}}
{{- end -}}
{{- $annotations = merge $annotations .Values.podAnnotations -}}
{{- if $annotations -}}
{{- toYaml $annotations -}}
{{- end -}}
{{- end }}

{{/*
The container's environment: what the chart owns first, then config under the mock's own
variable names, then extraEnv, which may not name a variable set before it.
*/}}
{{- define "smart-id-mock.env" -}}
{{- $owned := dict "PORT" "the chart (the container port is fixed; change service.port)" "PKI_BASE_URL" "pki.baseUrl" -}}
- name: PORT
  value: {{ include "smart-id-mock.containerPort" . | quote }}
- name: PKI_BASE_URL
  value: {{ include "smart-id-mock.pkiBaseUrl" . | quote }}
{{- range $name, $value := .Values.config }}
{{- $_ := set $owned $name (printf "config.%s" $name) }}
{{- if not (kindIs "invalid" $value) }}
- name: {{ $name }}
  value: {{ include "smart-id-mock.envValue" $value | quote }}
{{- end }}
{{- end }}
{{- range .Values.extraEnv }}
{{- if hasKey $owned .name }}
{{- fail (printf "extraEnv must not set %s: that variable is set by %s. Change it there and remove it from extraEnv." .name (get $owned .name)) }}
{{- end }}
{{- end }}
{{- with .Values.extraEnv }}
{{ toYaml . }}
{{- end }}
{{- end }}

{{/*
The pod-level security context of both pods. Everything but the ids is fixed: the Pod Security
"restricted" profile is not a default that values can weaken.
*/}}
{{- define "smart-id-mock.podSecurityContext" -}}
runAsNonRoot: true
{{- with .Values.security.runAsUser }}
runAsUser: {{ . }}
{{- end }}
{{- with .Values.security.runAsGroup }}
runAsGroup: {{ . }}
{{- end }}
seccompProfile:
  type: RuntimeDefault
{{- end }}

{{/*
The container-level security context of every container the chart runs.
*/}}
{{- define "smart-id-mock.containerSecurityContext" -}}
allowPrivilegeEscalation: false
readOnlyRootFilesystem: true
privileged: false
capabilities:
  drop:
    - ALL
{{- end }}

{{/*
A probe on the health path. Usage: include "smart-id-mock.probe" (dict "root" $ "probe" .Values.probes.liveness)
*/}}
{{- define "smart-id-mock.probe" -}}
httpGet:
  path: {{ .root.Values.probes.path }}
  port: http
periodSeconds: {{ .probe.periodSeconds }}
timeoutSeconds: {{ .probe.timeoutSeconds }}
failureThreshold: {{ .probe.failureThreshold }}
{{- end }}
