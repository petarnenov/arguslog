{{/* files/realm.json with this installation's dashboard URLs, SMTP relay and clients. */}}
{{- define "arguslog.realm" -}}
{{- $realm := .Files.Get "files/realm.json" | fromJson -}}
{{- $settings := .Values.keycloak.realm -}}
{{- $redirectUris := $settings.redirectUris -}}
{{- $webOrigins := $settings.webOrigins -}}
{{- if not $redirectUris -}}
{{- $redirectUris = list (printf "%s/*" (include "arguslog.publicUrl" (dict "root" . "name" "web"))) -}}
{{- end -}}
{{- if not $webOrigins -}}
{{- $webOrigins = list (include "arguslog.publicUrl" (dict "root" . "name" "web")) -}}
{{- end -}}
{{- $clients := list -}}
{{- range $client := $realm.clients -}}
{{- if eq $client.clientId "arguslog-web" -}}
{{- $_ := set $client "redirectUris" $redirectUris -}}
{{- $_ := set $client "webOrigins" $webOrigins -}}
{{- $_ := set $client.attributes "post.logout.redirect.uris" (join "##" $redirectUris) -}}
{{- end -}}
{{- if or (ne $client.clientId "arguslog-seed") $settings.seedClient.enabled -}}
{{- $clients = append $clients $client -}}
{{- end -}}
{{- end -}}
{{- $_ := set $realm "clients" $clients -}}
{{- $_ := set $realm "smtpServer" (include "arguslog.realmSmtp" . | fromJson) -}}
{{- toPrettyJson $realm -}}
{{- end -}}

{{/* Credentials stay placeholders that Keycloak resolves from its environment during the import. */}}
{{- define "arguslog.realmSmtp" -}}
{{- $smtp := .Values.keycloak.smtp -}}
{{- $host := $smtp.host -}}
{{- if and (not $host) .Values.bundled.mailhog.enabled -}}
{{- $host = include "arguslog.componentName" (dict "root" . "component" "mailhog") -}}
{{- end -}}
{{- $server := dict
    "host" (include "arguslog.required" (dict "key" "keycloak.smtp.host" "value" $host))
    "port" (toString (int $smtp.port))
    "from" (include "arguslog.required" (dict "key" "keycloak.smtp.from" "value" $smtp.from))
    "fromDisplayName" $smtp.fromDisplayName
    "starttls" (toString $smtp.starttls)
    "ssl" (toString $smtp.ssl)
    "auth" (toString $smtp.auth) -}}
{{- if $smtp.auth -}}
{{- $_ := set $server "user" "${KEYCLOAK_SMTP_USER}" -}}
{{- $_ := set $server "password" "${KEYCLOAK_SMTP_PASSWORD}" -}}
{{- end -}}
{{- toJson $server -}}
{{- end -}}
