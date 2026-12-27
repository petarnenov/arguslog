{{- define "arguslog.fullname" -}}
{{- if contains .Chart.Name .Release.Name -}}
{{- .Release.Name | trunc 40 | trimSuffix "-" -}}
{{- else -}}
{{- printf "%s-%s" .Release.Name .Chart.Name | trunc 40 | trimSuffix "-" -}}
{{- end -}}
{{- end -}}

{{/* Arguments: root, component */}}
{{- define "arguslog.componentName" -}}
{{- printf "%s-%s" (include "arguslog.fullname" .root) .component -}}
{{- end -}}

{{/* Arguments: root, component */}}
{{- define "arguslog.selectorLabels" -}}
app.kubernetes.io/name: {{ .root.Chart.Name }}
app.kubernetes.io/instance: {{ .root.Release.Name }}
app.kubernetes.io/component: {{ .component }}
{{- end -}}

{{/* Arguments: root, component */}}
{{- define "arguslog.labels" -}}
{{ include "arguslog.selectorLabels" . }}
app.kubernetes.io/version: {{ .root.Chart.AppVersion | quote }}
app.kubernetes.io/managed-by: {{ .root.Release.Service }}
helm.sh/chart: {{ printf "%s-%s" .root.Chart.Name .root.Chart.Version | quote }}
{{- end -}}

{{/* Arguments: key, value. Fails the rendering with the key name when the value is empty. */}}
{{- define "arguslog.required" -}}
{{- required (printf "%s is required" .key) .value -}}
{{- end -}}

{{/* Arguments: root, name */}}
{{- define "arguslog.image" -}}
{{- $registry := include "arguslog.required" (dict "key" "image.registry" "value" .root.Values.image.registry) -}}
{{- $tag := include "arguslog.required" (dict "key" "image.tag" "value" .root.Values.image.tag) -}}
{{- printf "%s/%s:%s" $registry .name $tag -}}
{{- end -}}
