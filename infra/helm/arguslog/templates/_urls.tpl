{{/* Arguments: root, name. Browser-facing base URL of a workload, without a trailing slash. */}}
{{- define "arguslog.publicUrl" -}}
{{- $url := index .root.Values.publicUrls .name -}}
{{- if not $url -}}
{{- $host := index .root.Values.ingress.hosts .name -}}
{{- if not (and .root.Values.ingress.enabled $host) -}}
{{- fail (printf "ingress.hosts.%s is required (or set publicUrls.%s)" .name .name) -}}
{{- end -}}
{{- $url = printf "https://%s" $host -}}
{{- end -}}
{{- trimSuffix "/" $url -}}
{{- end -}}

{{- define "arguslog.issuerUrl" -}}
{{- include "arguslog.required" (dict "key" "oidc.issuerUrl" "value" .Values.oidc.issuerUrl) -}}
{{- end -}}

{{- define "arguslog.keycloakPublicUrl" -}}
{{- include "arguslog.issuerUrl" . | trimSuffix "/realms/arguslog" -}}
{{- end -}}

{{- define "arguslog.jwkSetUrl" -}}
{{- if .Values.oidc.jwkSetUrl -}}
{{- .Values.oidc.jwkSetUrl -}}
{{- else if .Values.keycloak.enabled -}}
{{- printf "http://%s:8080/realms/arguslog/protocol/openid-connect/certs" (include "arguslog.componentName" (dict "root" . "component" "keycloak")) -}}
{{- end -}}
{{- end -}}

{{/* Arguments: root, key, url, database. Defaults to the bundled PostgreSQL when it is enabled. */}}
{{- define "arguslog.jdbcUrl" -}}
{{- $url := .url -}}
{{- if and (not $url) .root.Values.bundled.postgres.enabled -}}
{{- $url = printf "jdbc:postgresql://%s:5432/%s" (include "arguslog.componentName" (dict "root" .root "component" "postgres")) .database -}}
{{- end -}}
{{- include "arguslog.required" (dict "key" .key "value" $url) -}}
{{- end -}}
