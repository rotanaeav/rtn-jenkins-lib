import utils.config.Defaults

/**
 * dockerContainerRun
 * ==================
 * Master -> Slave deployment for rtn-jenkins-lib.
 *
 * Pulls the image on the target node, (optionally) logs into a private registry,
 * stops/removes any existing container, runs the new container with Traefik
 * labels (connected to 'traefik-net' by default or a custom network param) or
 * direct host port mapping, verifies it is running, and prunes dangling images.
 *
 * GroovyDoc
 * ---------
 * @param config.image             (required) pushed image reference, e.g. user/app:1.2.0
 * @param config.slaveLabel        (optional) if set, wraps execution in node(slaveLabel)
 * @param config.credentialsId     (optional) usernamePassword credential for private repos
 * @param config.registry          (optional, default '' for DockerHub)
 * @param config.containerName     (optional, default sanitized base image name)
 * @param config.project           (optional) Map returned by projectTypeScan
 * @param config.containerPort     (optional, default project.defaultPort ?: Defaults.PORT_WEB_STATIC)
 * @param config.hostPort          (optional) direct -p hostPort:containerPort mapping
 * @param config.domain            (optional) Traefik domain, e.g. 'app.example.com'
 * @param config.pathPrefix        (optional) Traefik path rule, e.g. '/api'
 * @param config.traefikNetwork    (optional, default Defaults.TRAEFIK_NETWORK = 'traefik-net')
 * @param config.network           (optional) alias for config.traefikNetwork
 * @param config.enableTls         (optional, default false) websecure entrypoint + letsencrypt resolver
 * @param config.envVars           (optional, default [:]) Map of -e KEY=VALUE runtime env vars
 * @param config.extraRunArgs      (optional, default '') extra docker run flags
 * @param config.cleanupOldImages  (optional, default true) docker image prune -f
 *
 * Example:
 *   dockerContainerRun(image: 'user/app:1.2.0', slaveLabel: 'slave-01',
 *                      domain: 'app.example.com', traefikNetwork: 'traefik-net')
 */

def call(Map config = [:]) {
    def image = config.image
    if (!image) {
        error "dockerContainerRun: image is required (pushed image reference)."
    }

    def slaveLabel = config.slaveLabel
    def credentialsId = config.credentialsId
    def registry = (config.registry ?: '').toString().trim().replaceAll(/\/+$/, '')
    def project = config.project
    def containerPort = config.containerPort
            ?: project?.defaultPort
            ?: Defaults.PORT_WEB_STATIC
    def hostPort = config.hostPort
    def domain = config.domain?.toString()?.trim()
    def pathPrefix = config.pathPrefix?.toString()?.trim()
    def traefikNetwork = (config.traefikNetwork ?: config.network ?: Defaults.TRAEFIK_NETWORK).toString().trim()
    boolean attachCustomOrTraefikNet = (domain || pathPrefix || config.traefikNetwork || config.network) as boolean
    def enableTls = config.enableTls != null ? config.enableTls : false
    def envVars = config.envVars ?: [:]
    def extraRunArgs = config.extraRunArgs ?: ''
    def cleanupOldImages = config.cleanupOldImages != null ? config.cleanupOldImages : true

    // Default container name: sanitized base image name (strip registry/tag)
    def containerName = config.containerName?.toString()?.trim()
    if (!containerName) {
        def base = image.toString().replaceAll(/.*\//, '')   // strip registry/namespace
        base = base.replaceAll(/:[^:]*$/, '')                // strip tag
        containerName = base.toLowerCase().replaceAll(/[^a-z0-9._\-]/, '-').replaceAll(/^[._\-]+|[._\-]+$/, '')
    }
    if (!containerName) {
        containerName = 'app'
    }

    def routerName = containerName.replaceAll(/[^a-zA-Z0-9]/, '') ?: 'app'

    def run = {
        echo "=== dockerContainerRun ==="
        echo "Image           : ${image}"
        echo "Container name  : ${containerName}"
        echo "Container port  : ${containerPort}"
        echo "Host port       : ${hostPort ?: '(none)'}"
        echo "Domain          : ${domain ?: '(none)'}"
        echo "Path prefix     : ${pathPrefix ?: '(none)'}"
        echo "Traefik TLS     : ${enableTls}"
        echo "Docker network  : ${attachCustomOrTraefikNet ? traefikNetwork : 'bridge (default)'}"
        echo "Executing node  : ${env.NODE_NAME}"

        // 1. Pull image (with optional private-registry login -> pull -> logout)
        if (credentialsId) {
            withCredentials([usernamePassword(credentialsId: credentialsId,
                                              usernameVariable: 'DOCKER_USER',
                                              passwordVariable: 'DOCKER_PASS')]) {
                try {
                    sh "set +x; printf '%s' \"\$DOCKER_PASS\" | docker login ${registry} -u \"\$DOCKER_USER\" --password-stdin"
                    sh "docker pull \"${image}\""
                } finally {
                    sh "docker logout ${registry} >/dev/null 2>&1 || true"
                }
            }
        } else {
            sh "docker pull \"${image}\""
        }

        // 2. Ensure target Docker network exists when using Traefik or a custom network
        if (attachCustomOrTraefikNet) {
            def netStatus = sh(script: "docker network inspect \"${traefikNetwork}\" >/dev/null 2>&1", returnStatus: true)
            if (netStatus != 0) {
                sh "docker network create \"${traefikNetwork}\""
                echo "dockerContainerRun: created network ${traefikNetwork}"
            }
        }

        // 3. Stop/remove existing container
        sh "docker rm -f \"${containerName}\" >/dev/null 2>&1 || true"

        // 4. Build docker run flags
        def runArgs = [
            "--restart unless-stopped",
            "--name \"${containerName}\""
        ]

        if (attachCustomOrTraefikNet) {
            runArgs.add("--network \"${traefikNetwork}\"")
        }

        if (hostPort) {
            runArgs.add("-p ${hostPort}:${containerPort}")
        }

        envVars.each { k, v ->
            runArgs.add("-e \"${k}=${v}\"")
        }

        // 5. Traefik labels (single-quoted so /bin/sh never evaluates backticks, parentheses, or &&)
        if (domain || pathPrefix) {
            def bt = '`'
            def ruleParts = []
            if (domain) {
                ruleParts.add("Host(${bt}${domain}${bt})")
            }
            if (pathPrefix) {
                ruleParts.add("PathPrefix(${bt}${pathPrefix}${bt})")
            }
            // Combine Host(...) && PathPrefix(...) when both are specified
            def rule = ruleParts.join(' && ')
            def entrypoint = enableTls ? 'websecure' : 'web'

            runArgs.add("--label 'traefik.enable=true'")
            runArgs.add("--label 'traefik.docker.network=${traefikNetwork}'")
            runArgs.add("--label 'traefik.http.routers.${routerName}.rule=${rule}'")
            runArgs.add("--label 'traefik.http.routers.${routerName}.entrypoints=${entrypoint}'")
            runArgs.add("--label 'traefik.http.services.${routerName}.loadbalancer.server.port=${containerPort}'")
            if (enableTls) {
                runArgs.add("--label 'traefik.http.routers.${routerName}.tls=true'")
                runArgs.add("--label 'traefik.http.routers.${routerName}.tls.certresolver=letsencrypt'")
            }
        }

        if (extraRunArgs) {
            runArgs.add(extraRunArgs)
        }

        runArgs.add("\"${image}\"")

        echo "dockerContainerRun: starting container ${containerName}"
        sh "docker run -d ${runArgs.join(' ')}"

        // 6. Verify container is running
        def ps = sh(script: "docker ps -q -f \"name=^/${containerName}\$\" -f \"name=^${containerName}\$\"", returnStdout: true).trim()
        if (!ps) {
            error "dockerContainerRun: container '${containerName}' is not running after startup. Check 'docker logs ${containerName}'."
        }
        echo "dockerContainerRun: container ${containerName} is running (id: ${ps})"

        // 7. Prune dangling images
        if (cleanupOldImages) {
            sh "docker image prune -f"
        }
    }

    if (slaveLabel) {
        node(slaveLabel) {
            run()
        }
    } else {
        run()
    }
}
