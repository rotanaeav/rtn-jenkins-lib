/**
 * dockerPush
 * ==========
 * Secure registry push for rtn-jenkins-lib.
 *
 * Logs in safely via --password-stdin, tags, pushes to DockerHub (or custom
 * registry), logs out, and returns the pushed image reference.
 *
 * GroovyDoc
 * ---------
 * @param config.image         (required) image reference from dockerBuild
 * @param config.credentialsId (required) Jenkins usernamePassword credential ID (no hardcoded default)
 * @param config.registry      (optional, default '' for DockerHub, e.g. 'ghcr.io')
 * @return String pushed image reference
 *
 * Example:
 *   def pushed = dockerPush(image: image, credentialsId: 'dockerhub')
 */

def call(Map config = [:]) {
    def image = config.image
    if (!image) {
        error "dockerPush: image is required (image reference from dockerBuild)."
    }
    def credentialsId = config.credentialsId
    if (!credentialsId) {
        error "dockerPush: credentialsId is required (Jenkins usernamePassword credential ID)."
    }
    def registry = (config.registry ?: '').toString().trim().replaceAll(/\/+$/, '')

    def pushedImage
    withCredentials([usernamePassword(credentialsId: credentialsId,
                                      usernameVariable: 'DOCKER_USER',
                                      passwordVariable: 'DOCKER_PASS')]) {
        def dockerUser = env.DOCKER_USER
        def target = image.toString().trim()

        // 1. Add user namespace if image does not already contain one
        if (!target.contains('/')) {
            target = "${dockerUser}/${target}"
        }
        // 2. Prefix custom registry host if specified and not already prefixed
        if (registry && !target.startsWith("${registry}/")) {
            target = "${registry}/${target}"
        }

        echo "=== dockerPush ==="
        echo "Registry      : ${registry ?: 'DockerHub'}"
        echo "Target image  : ${target}"
        echo "Executing node: ${env.NODE_NAME}"

        try {
            // Login via --password-stdin (password never echoed to console)
            sh "set +x; printf '%s' \"\$DOCKER_PASS\" | docker login ${registry} -u \"\$DOCKER_USER\" --password-stdin"

            if (target != image) {
                sh "docker tag \"${image}\" \"${target}\""
            }

            sh "docker push \"${target}\""
            pushedImage = target
        } finally {
            sh "docker logout ${registry} >/dev/null 2>&1 || true"
        }
    }

    echo "dockerPush: pushed ${pushedImage}"
    return pushedImage
}
