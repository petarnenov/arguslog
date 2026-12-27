{{/* Arguments: root, component, runtimeConfig. Caddy image with a mounted runtime-config.js. */}}
{{- define "arguslog.staticSite" -}}
{{- $config := index .root.Values .component -}}
{{- $configName := printf "%s-runtime-config" (include "arguslog.componentName" .) -}}
{{- $script := printf "window.__ARGUSLOG_CONFIG__ = %s;\n" (toPrettyJson .runtimeConfig) -}}
apiVersion: v1
kind: ConfigMap
metadata:
  name: {{ $configName }}
  labels:
    {{- include "arguslog.labels" . | nindent 4 }}
data:
  runtime-config.js: {{ $script | quote }}
---
{{ include "arguslog.deployment" (dict
    "root" .root
    "component" .component
    "config" $config
    "image" (include "arguslog.image" (dict "root" .root "name" .component))
    "uid" 10001
    "command" (list "caddy" "run" "--config" "/etc/caddy/Caddyfile" "--adapter" "caddyfile")
    "ports" (dict "http" 8080)
    "env" (include "arguslog.env" (dict "plain" (dict "PORT" "8080") "user" $config.env))
    "probes" (dict "port" "http" "liveness" "/healthz" "readiness" "/healthz" "startupFailures" 24)
    "writable" (dict "tmp" "/tmp" "caddy-config" "/config" "caddy-data" "/data")
    "configMounts" (list (dict "volume" "runtime-config" "configMap" $configName "mountPath" "/srv/runtime-config.js" "subPath" "runtime-config.js"))
    "checksum" (sha256sum $script)) }}
---
{{ include "arguslog.service" (dict "root" .root "component" .component "ports" (list (dict "name" "http" "port" 8080))) }}
{{- end -}}
