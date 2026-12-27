{{/*
Deployment of a Java service. Arguments: root, component, port, plain, secrets (list of
secretRefs), startupFailures.
*/}}
{{- define "arguslog.javaDeployment" -}}
{{- $config := index .root.Values .component -}}
{{- $plain := merge (dict "PORT" (toString .port) "ARGUSLOG_RELEASE" .root.Values.image.tag) .plain -}}
{{- $env := include "arguslog.env" (dict "plain" $plain "secrets" .secrets "user" $config.env) -}}
{{- include "arguslog.deployment" (dict
    "root" .root
    "component" .component
    "config" $config
    "image" (include "arguslog.image" (dict "root" .root "name" .component))
    "uid" 10001
    "ports" (dict "http" .port)
    "env" $env
    "probes" (dict "port" "http" "liveness" "/actuator/health/liveness" "readiness" "/actuator/health/readiness" "startupFailures" .startupFailures)
    "writable" (dict "tmp" "/tmp")) -}}
{{- end -}}

{{/* Arguments: root, secret, valuesKey. The database and Redis credentials of a Java service. */}}
{{- define "arguslog.dataStoreRefs" -}}
{{- $database := include "arguslog.secretRefs" (dict "secret" .secret "valuesKey" .valuesKey "pairs" (dict "DATABASE_USER" "username" "DATABASE_PASSWORD" "password")) | fromJson -}}
{{- $redis := include "arguslog.secretRefs" (dict "secret" .root.Values.redis.existingSecret "valuesKey" "redis.existingSecret" "pairs" (dict "REDIS_URL" "url")) | fromJson -}}
{{- dict "refs" (concat $database.refs $redis.refs) | toJson -}}
{{- end -}}

{{/* Settings shared by api and worker, the two users of object storage and stored credentials. */}}
{{- define "arguslog.objectStorageEnv" -}}
{{- dict
    "R2_ENDPOINT" (include "arguslog.required" (dict "key" "objectStorage.endpoint" "value" .Values.objectStorage.endpoint))
    "R2_BUCKET" (include "arguslog.required" (dict "key" "objectStorage.bucket" "value" .Values.objectStorage.bucket))
    | toJson -}}
{{- end -}}

{{- define "arguslog.encryptedDataRefs" -}}
{{- $storage := include "arguslog.secretRefs" (dict "secret" .Values.objectStorage.existingSecret "valuesKey" "objectStorage.existingSecret" "pairs" (dict "R2_ACCESS_KEY" "accessKey" "R2_SECRET_KEY" "secretKey")) | fromJson -}}
{{- $alerts := include "arguslog.secretRefs" (dict "secret" .Values.secrets.existingSecret "valuesKey" "secrets.existingSecret" "pairs" (dict "ARGUSLOG_ALERTS_SECRET_KEY" "ARGUSLOG_ALERTS_SECRET_KEY")) | fromJson -}}
{{- dict "refs" (concat $storage.refs $alerts.refs) | toJson -}}
{{- end -}}
