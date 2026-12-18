import utils.config.Defaults

/**
 * traefikSetup
 * ============
 * Optional Traefik reverse-proxy bootstrap on a Slave node for rtn-jenkins-lib.
 *
 * Idempotently creates the Docker network (defaults to 'traefik-net', customizable
 * via network / traefikNetwork) and starts the traefik container connected to
 * /var/run/docker.sock:ro if it is not already running.
 *
 * GroovyDoc
 * ---------
 * @param config.slaveLabel       (optional) if set, executes inside node(slaveLabel)
 * @param config.traefikImage     (optional, default Defaults.TRAEFIK_IMAGE = 'traefik:latest')
 * @param config.network          (optional, default Defaults.TRAEFIK_NETWORK = 'traefik-net')
 * @param config.traefikNetwork   (optional) alias for config.network
 * @param config.containerName    (optional, default Defaults.TRAEFIK_CONTAINER = 'traefik')
 * @param config.httpPort               (optional, default 80)
 * @param config.httpsPort              (optional, default 443)
 * @param config.enableDashboard        (optional, default true)
 * @param config.dashboardPort          (optional, default Defaults.TRAEFIK_DASHBOARD_PORT = 8080)
 * @param config.dashboardDomain        (optional) route dashboard on a domain (e.g. 'traefik.domain.com') instead of :8080
 * @param config.dashboardCredentialsId (required when dashboardDomain is set) Jenkins usernamePassword credential ID for BasicAuth
 * @param config.credentialsId          (optional) alias for dashboardCredentialsId
 * @param config.acmeEmail              (optional) enables Let's Encrypt TLS resolver on :443
 * @param config.recreate               (optional, default false) force recreate container if already running
 *
 * Examples:
 *   traefikSetup(slaveLabel: 'slave-01')
 *   traefikSetup(slaveLabel: 'slave-01', acmeEmail: 'ops@example.com',
 *                dashboardDomain: 'traefik.example.com', dashboardCredentialsId: 'traefik-dashboard')
 */

def call(Map config = [:]) {
    def slaveLabel = config.slaveLabel
    def traefikImage = config.traefikImage ?: Defaults.TRAEFIK_IMAGE
    def network = (config.network ?: config.traefikNetwork ?: Defaults.TRAEFIK_NETWORK).toString().trim()
    def containerName = (config.containerName ?: Defaults.TRAEFIK_CONTAINER).toString().trim()
    def httpPort = config.httpPort ?: 80
    def httpsPort = config.httpsPort ?: 443
    def enableDashboard = config.enableDashboard != null ? config.enableDashboard : true
    def dashboardPort = config.dashboardPort ?: Defaults.TRAEFIK_DASHBOARD_PORT
    def dashboardDomain = config.dashboardDomain?.toString()?.trim()
    def dashboardCredentialsId = (config.dashboardCredentialsId ?: config.credentialsId)?.toString()?.trim()
    def acmeEmail = config.acmeEmail?.toString()?.trim()
    def recreate = config.recreate != null ? (config.recreate as boolean) : false

    boolean useDomainDashboard = (enableDashboard && dashboardDomain) as boolean
    if (useDomainDashboard && !dashboardCredentialsId) {
        error "traefikSetup: dashboardCredentialsId (Jenkins 'Username with password' credential ID) is required when dashboardDomain ('${dashboardDomain}') is set."
    }

    def dashboardSummary
    if (!enableDashboard) {
        dashboardSummary = 'disabled'
    } else if (useDomainDashboard) {
        dashboardSummary = "${acmeEmail ? 'https' : 'http'}://${dashboardDomain}/dashboard/ (credential: ${dashboardCredentialsId})"
    } else {
        dashboardSummary = "true (:${dashboardPort})"
    }

    def run = {
        echo "=== traefikSetup ==="
        echo "Traefik image : ${traefikImage}"
        echo "Network       : ${network}"
        echo "Container     : ${containerName}"
        echo "HTTP port     : ${httpPort} (entrypoint: web)"
        echo "HTTPS port    : ${httpsPort} (entrypoint: websecure)"
        echo "Dashboard     : ${dashboardSummary}"
        echo "ACME email    : ${acmeEmail ?: '(none - HTTP mode)'}"
        echo "Executing node: ${env.NODE_NAME}"

        // 1. Idempotent network creation
        def netStatus = sh(script: "docker network inspect \"${network}\" >/dev/null 2>&1", returnStatus: true)
        if (netStatus != 0) {
            sh "docker network create \"${network}\""
            echo "traefikSetup: created network ${network}"
        } else {
            echo "traefikSetup: network ${network} already exists"
        }

        // 2. Start traefik container if not already running (or when recreate: true)
        def running = recreate ? 1 : sh(script: "docker ps -q -f \"name=^/${containerName}\$\" -f \"name=^${containerName}\$\" | grep -q .", returnStatus: true)
        if (running != 0) {
            sh "docker rm -f \"${containerName}\" >/dev/null 2>&1 || true"

            def cmd = [
                "docker run -d",
                "--restart unless-stopped",
                "--name \"${containerName}\"",
                "--network \"${network}\"",
                "-p ${httpPort}:${httpPort}",
                "-p ${httpsPort}:${httpsPort}",
            ]

            if (enableDashboard && !useDomainDashboard) {
                cmd.add("-p ${dashboardPort}:8080")
            }
            if (acmeEmail) {
                cmd.add("-v traefik-letsencrypt:/letsencrypt")
            }
            cmd.add("-v /var/run/docker.sock:/var/run/docker.sock:ro")

            // Self-route Traefik Dashboard on dashboardDomain with BasicAuth (no :8080 host port exposed)
            if (useDomainDashboard) {
                def bt = '`'
                def entrypoint = acmeEmail ? 'websecure' : 'web'
                cmd.add("--label 'traefik.enable=true'")
                cmd.add("--label 'traefik.docker.network=${network}'")
                cmd.add("--label 'traefik.http.routers.traefik-dashboard.rule=Host(${bt}${dashboardDomain}${bt})'")
                cmd.add("--label 'traefik.http.routers.traefik-dashboard.entrypoints=${entrypoint}'")
                cmd.add("--label 'traefik.http.routers.traefik-dashboard.service=api@internal'")
                cmd.add("--label 'traefik.http.routers.traefik-dashboard.middlewares=traefik-dashboard-auth'")
                cmd.add('--label "traefik.http.middlewares.traefik-dashboard-auth.basicauth.users=${DASH_USER}:{SHA}${DASH_SHA}"')
                if (acmeEmail) {
                    cmd.add("--label 'traefik.http.routers.traefik-dashboard.tls=true'")
                    cmd.add("--label 'traefik.http.routers.traefik-dashboard.tls.certresolver=letsencrypt'")
                }
            }

            cmd.add("\"${traefikImage}\"")
            if (useDomainDashboard) {
                cmd.add("--api.dashboard=true")
            } else {
                cmd.add("--api.insecure=${enableDashboard}")
            }
            cmd.add("--providers.docker=true")
            cmd.add("--providers.docker.exposedbydefault=false")
            cmd.add("--providers.docker.network=${network}")
            cmd.add("--entrypoints.web.address=:${httpPort}")
            cmd.add("--entrypoints.websecure.address=:${httpsPort}")

            if (acmeEmail) {
                cmd.add("--certificatesresolvers.letsencrypt.acme.tlschallenge=true")
                cmd.add("--certificatesresolvers.letsencrypt.acme.email=${acmeEmail}")
                cmd.add("--certificatesresolvers.letsencrypt.acme.storage=/letsencrypt/acme.json")
            }

            if (useDomainDashboard) {
                withCredentials([usernamePassword(credentialsId: dashboardCredentialsId,
                                                  usernameVariable: 'DASH_USER',
                                                  passwordVariable: 'DASH_PASS')]) {
                    sh """
                        set +x
                        if command -v openssl >/dev/null 2>&1; then
                            DASH_SHA=\$(printf '%s' "\$DASH_PASS" | openssl dgst -sha1 -binary | openssl base64 | tr -d '\\r\\n')
                        elif command -v python3 >/dev/null 2>&1; then
                            DASH_SHA=\$(python3 -c 'import os,hashlib,base64; print(base64.b64encode(hashlib.sha1(os.environ["DASH_PASS"].encode("utf-8")).digest()).decode("ascii"))')
                        else
                            echo "traefikSetup: ERROR - openssl or python3 is required on Slave to hash dashboardCredentialsId." >&2
                            exit 1
                        fi
                        ${cmd.join(' \\\n                        ')}
                    """
                }
            } else {
                sh cmd.join(' \\\n    ')
            }
            echo "traefikSetup: started container ${containerName}"
        } else {
            echo "traefikSetup: container ${containerName} already running"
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
