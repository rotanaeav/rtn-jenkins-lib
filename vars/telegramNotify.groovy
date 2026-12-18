/**
 * telegramNotify
 * ==============
 * Stage-by-stage & node-aware Telegram notifications for rtn-jenkins-lib.
 *
 * Reports stage progress and final pipeline result to Telegram, showing the
 * executing Jenkins node (env.NODE_NAME) and stage (env.STAGE_NAME).
 *
 * Supports two auth styles:
 *   1. credentialsId (usernamePassword: username = chatId, password = botToken), OR
 *   2. chatId + tokenCredentialsId (Secret Text) OR chatId + token
 *
 * Messages are HTML-formatted (safer than MarkdownV2 escaping) and sent via curl
 * inside withCredentials + set +x so the bot token stays masked and is never
 * echoed to console logs.
 *
 * GroovyDoc
 * ---------
 * @param config.credentialsId      (optional) usernamePassword: username=chatId, password=botToken
 * @param config.chatId             (optional) Telegram chat id (style 2)
 * @param config.tokenCredentialsId (optional) Secret Text credential id holding bot token
 * @param config.token              (optional) raw bot token (style 2, prefer Jenkins credentials)
 * @param config.status             (optional, default currentBuild.currentResult) 'started' | 'success' | 'failed'
 * @param config.stage              (optional, default env.STAGE_NAME)
 * @param config.nodeName           (optional, default env.NODE_NAME ?: 'master')
 * @param config.project            (optional) Map returned by projectTypeScan
 * @param config.image              (optional) deployed image tag
 * @param config.url                (optional) deployed URL / domain
 * @param config.note               (optional) extra text
 *
 * Example:
 *   telegramNotify(credentialsId: 'telegram', status: 'success', stage: 'Deploy',
 *                  project: project, image: image, url: 'https://app.example.com')
 */

def call(Map config = [:]) {
    def credentialsId = config.credentialsId
    def chatId = config.chatId
    def tokenCredentialsId = config.tokenCredentialsId
    def rawToken = config.token

    if (!credentialsId && !chatId) {
        error "telegramNotify: provide either credentialsId (username=chatId, password=botToken) or chatId."
    }
    if (!credentialsId && !tokenCredentialsId && !rawToken) {
        error "telegramNotify: provide credentialsId, tokenCredentialsId, or token."
    }

    def status = config.status ?: (currentBuild?.currentResult ?: 'SUCCESS')
    def stage = config.stage ?: env.STAGE_NAME ?: 'Pipeline'
    def nodeName = config.nodeName ?: env.NODE_NAME ?: 'master'
    def project = config.project
    def image = config.image
    def url = config.url
    def note = config.note
    def buildUrl = env.BUILD_URL ?: ''

    def message = buildMessage(status, stage, nodeName, project, image, url, note, buildUrl)

    echo "=== telegramNotify ==="
    echo "Status : ${status}"
    echo "Stage  : ${stage}"
    echo "Node   : ${nodeName}"

    def sendCurl = {
        sh '''
            set +x
            curl --fail --silent --show-error -X POST \
                "https://api.telegram.org/bot${TG_BOT_TOKEN}/sendMessage" \
                --data-urlencode "chat_id=${TG_CHAT_ID}" \
                --data-urlencode "parse_mode=HTML" \
                --data-urlencode "disable_web_page_preview=true" \
                --data-urlencode "text=${TG_MESSAGE}" > /dev/null
        '''
    }

    if (credentialsId) {
        withCredentials([usernamePassword(credentialsId: credentialsId,
                                          usernameVariable: 'TG_CHAT_ID',
                                          passwordVariable: 'TG_BOT_TOKEN')]) {
            withEnv(["TG_MESSAGE=${message}"]) {
                sendCurl()
            }
        }
    } else if (tokenCredentialsId) {
        withCredentials([string(credentialsId: tokenCredentialsId, variable: 'TG_BOT_TOKEN')]) {
            withEnv(["TG_CHAT_ID=${chatId}", "TG_MESSAGE=${message}"]) {
                sendCurl()
            }
        }
    } else {
        withEnv(["TG_CHAT_ID=${chatId}", "TG_BOT_TOKEN=${rawToken}", "TG_MESSAGE=${message}"]) {
            sendCurl()
        }
    }
}

/** Build a single clean HTML message body. */
private String buildMessage(status, stage, nodeName, project, image, url, note, buildUrl) {
    def statusUpper = status.toString().toUpperCase()
    def emoji = statusEmoji(statusUpper)
    def jobTitle = env.JOB_NAME ?: 'Jenkins Pipeline'

    def lines = []
    lines.add("${emoji} <b>${escapeHtml(jobTitle)}</b>")
    lines.add("<b>Status:</b> <code>${escapeHtml(statusUpper)}</code>")

    if (project?.name) {
        def labelPart = project.label ? " (${escapeHtml(project.label as String)})" : ''
        def verPart = project.version ? " v${escapeHtml(project.version as String)}" : ''
        lines.add("<b>Project:</b> ${escapeHtml(project.name as String)}${labelPart}${verPart}")
    }

    lines.add("<b>Stage:</b> ${escapeHtml(stage as String)}")
    lines.add("<b>Node:</b> <code>${escapeHtml(nodeName as String)}</code>")
    lines.add("<b>Build:</b> #${escapeHtml((env.BUILD_NUMBER ?: '?') as String)}")

    if (image) {
        lines.add("<b>Image:</b> <code>${escapeHtml(image as String)}</code>")
    }
    if (url) {
        lines.add("<b>App URL:</b> <a href=\"${escapeHtml(url as String)}\">${escapeHtml(url as String)}</a>")
    }
    if (note) {
        lines.add("<b>Note:</b> <i>${escapeHtml(note as String)}</i>")
    }
    if (buildUrl) {
        lines.add("<a href=\"${escapeHtml(buildUrl as String)}\">Open Build in Jenkins</a>")
    }

    return lines.join("\n")
}

private String statusEmoji(String statusUpper) {
    switch (statusUpper) {
        case 'STARTED':
        case 'RUNNING':
            return '⏳'
        case 'SUCCESS':
        case 'SUCCESSFUL':
        case 'STABLE':
            return '✅'
        case 'FAILED':
        case 'FAILURE':
        case 'UNSTABLE':
            return '❌'
        case 'ABORTED':
            return '🛑'
        default:
            return 'ℹ️'
    }
}

/** Minimal HTML escape for user-provided values. */
private String escapeHtml(String value) {
    if (value == null) return ''
    String escaped = value.toString()
    escaped = escaped.replace('&', '&amp;')
    escaped = escaped.replace('<', '&lt;')
    escaped = escaped.replace('>', '&gt;')
    escaped = escaped.replace('"', '&quot;')
    escaped = escaped.replace("'", '&#39;')
    return escaped
}
