{{/*
Arguments: plain (name to value), secrets (list of name, valuesKey, secret, key, optional),
user (<workload>.env). A user entry overrides a plain one; it cannot replace a Secret reference.
*/}}
{{- define "arguslog.env" -}}
{{- $plain := .plain | default dict -}}
{{- range $name, $value := .user -}}
{{- $_ := set $plain $name $value -}}
{{- end -}}
{{- range .secrets }}
{{- if hasKey $plain .name }}
{{- fail (printf "%s is read from the Secret named by %s and cannot be set in env" .name .valuesKey) }}
{{- end }}
- name: {{ .name }}
  valueFrom:
    secretKeyRef:
      name: {{ include "arguslog.required" (dict "key" .valuesKey "value" .secret) }}
      key: {{ .key }}
      {{- if .optional }}
      optional: true
      {{- end }}
{{- end }}
{{- range $name, $value := $plain }}
- name: {{ $name }}
  value: {{ $value | quote }}
{{- end }}
{{- end -}}

{{/* Arguments: secret, valuesKey, pairs (env name to Secret key). Returns {"refs": [...]} as JSON. */}}
{{- define "arguslog.secretRefs" -}}
{{- $refs := list -}}
{{- range $name, $key := .pairs -}}
{{- $refs = append $refs (dict "name" $name "key" $key "secret" $.secret "valuesKey" $.valuesKey "optional" ($.optional | default false)) -}}
{{- end -}}
{{- dict "refs" $refs | toJson -}}
{{- end -}}

{{/* Arguments: root, names. Optional keys of secrets.existingSecret, named after their variable. */}}
{{- define "arguslog.optionalAppSecretRefs" -}}
{{- $pairs := dict -}}
{{- range .names -}}
{{- $_ := set $pairs . . -}}
{{- end -}}
{{- include "arguslog.secretRefs" (dict "secret" .root.Values.secrets.existingSecret "valuesKey" "secrets.existingSecret" "pairs" $pairs "optional" true) -}}
{{- end -}}
