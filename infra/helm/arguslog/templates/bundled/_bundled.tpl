{{/* Arguments: root, component, storage */}}
{{- define "arguslog.volumeClaim" -}}
apiVersion: v1
kind: PersistentVolumeClaim
metadata:
  name: {{ include "arguslog.componentName" . }}
  labels:
    {{- include "arguslog.labels" . | nindent 4 }}
spec:
  accessModes: [ReadWriteOnce]
  resources:
    requests:
      storage: {{ .storage }}
{{- end -}}

{{/* Arguments: name, valuesKey, secret, key */}}
{{- define "arguslog.bundledSecretEnv" -}}
- name: {{ .name }}
  valueFrom:
    secretKeyRef:
      name: {{ include "arguslog.required" (dict "key" .valuesKey "value" .secret) }}
      key: {{ .key }}
{{- end -}}
