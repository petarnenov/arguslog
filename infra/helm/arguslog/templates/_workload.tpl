{{/*
Deployment of one Arguslog workload, hardened the same way for all of them.
Arguments: root, component, image, config (the values block), uid, ports (name to number),
env (rendered list), probes (liveness, readiness, port, startupFailures), writable (volume name to
path). Optional: command, configMounts (list of volume, configMap, mountPath, subPath),
checksum, strategy.
*/}}
{{- define "arguslog.deployment" -}}
apiVersion: apps/v1
kind: Deployment
metadata:
  name: {{ include "arguslog.componentName" . }}
  labels:
    {{- include "arguslog.labels" . | nindent 4 }}
spec:
  replicas: {{ .config.replicas }}
  {{- with .strategy }}
  strategy:
    type: {{ . }}
  {{- end }}
  selector:
    matchLabels:
      {{- include "arguslog.selectorLabels" . | nindent 6 }}
  template:
    metadata:
      labels:
        {{- include "arguslog.labels" . | nindent 8 }}
      {{- with .checksum }}
      annotations:
        checksum/config: {{ . }}
      {{- end }}
    spec:
      automountServiceAccountToken: false
      # Service links would inject variables such as REDIS_PORT that collide with configuration.
      enableServiceLinks: false
      {{- with .root.Values.image.pullSecrets }}
      imagePullSecrets:
        {{- toYaml . | nindent 8 }}
      {{- end }}
      securityContext:
        runAsNonRoot: true
        runAsUser: {{ .uid }}
        runAsGroup: {{ .uid }}
        seccompProfile:
          type: RuntimeDefault
      containers:
        - name: {{ .component }}
          image: {{ .image | quote }}
          {{- with .command }}
          command:
            {{- toYaml . | nindent 12 }}
          {{- end }}
          securityContext:
            allowPrivilegeEscalation: false
            readOnlyRootFilesystem: true
            capabilities:
              drop: [ALL]
          ports:
            {{- range $name, $port := .ports }}
            - name: {{ $name }}
              containerPort: {{ $port }}
            {{- end }}
          env:
            {{- .env | trim | nindent 12 }}
          {{- include "arguslog.probes" .probes | nindent 10 }}
          {{- with .config.resources }}
          resources:
            {{- toYaml . | nindent 12 }}
          {{- end }}
          volumeMounts:
            {{- range $volume, $path := .writable }}
            - name: {{ $volume }}
              mountPath: {{ $path }}
            {{- end }}
            {{- range .configMounts }}
            - name: {{ .volume }}
              mountPath: {{ .mountPath }}
              {{- with .subPath }}
              subPath: {{ . }}
              {{- end }}
              readOnly: true
            {{- end }}
      volumes:
        {{- range $volume, $path := .writable }}
        - name: {{ $volume }}
          emptyDir: {}
        {{- end }}
        {{- range .configMounts }}
        - name: {{ .volume }}
          configMap:
            name: {{ .configMap }}
        {{- end }}
{{- end -}}

{{/* Arguments: liveness, readiness (paths), port, startupFailures (5 s apart) */}}
{{- define "arguslog.probes" -}}
startupProbe:
  httpGet:
    path: {{ .readiness }}
    port: {{ .port }}
  periodSeconds: 5
  failureThreshold: {{ .startupFailures }}
livenessProbe:
  httpGet:
    path: {{ .liveness }}
    port: {{ .port }}
  periodSeconds: 10
  timeoutSeconds: 5
readinessProbe:
  httpGet:
    path: {{ .readiness }}
    port: {{ .port }}
  periodSeconds: 10
  timeoutSeconds: 5
{{- end -}}

{{/* Arguments: root, component, ports (list of name, port, nodePort). Optional: clusterIP. */}}
{{- define "arguslog.service" -}}
{{- $nodePorts := false -}}
{{- range .ports -}}
{{- if .nodePort -}}
{{- $nodePorts = true -}}
{{- end -}}
{{- end -}}
apiVersion: v1
kind: Service
metadata:
  name: {{ include "arguslog.componentName" . }}
  labels:
    {{- include "arguslog.labels" . | nindent 4 }}
spec:
  type: {{ ternary "NodePort" "ClusterIP" $nodePorts }}
  {{- with .clusterIP }}
  clusterIP: {{ . }}
  {{- end }}
  selector:
    {{- include "arguslog.selectorLabels" . | nindent 4 }}
  ports:
    {{- range .ports }}
    - name: {{ .name }}
      port: {{ .port }}
      targetPort: {{ .name }}
      {{- with .nodePort }}
      nodePort: {{ . }}
      {{- end }}
    {{- end }}
{{- end -}}
