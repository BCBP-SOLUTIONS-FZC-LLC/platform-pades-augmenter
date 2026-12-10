{{- define "aug.name" -}}platform-pades-augmenter{{- end -}}
{{- define "aug.labels" -}}
app.kubernetes.io/name: {{ include "aug.name" . }}
app.kubernetes.io/instance: {{ .Release.Name }}
app.kubernetes.io/version: {{ .Chart.AppVersion | quote }}
app.kubernetes.io/managed-by: {{ .Release.Service }}
{{- end -}}
{{- define "aug.selector" -}}
app.kubernetes.io/name: {{ include "aug.name" . }}
app.kubernetes.io/instance: {{ .Release.Name }}
{{- end -}}
{{- define "aug.require" -}}{{ required (printf "%s is required" .name) .value }}{{- end -}}
