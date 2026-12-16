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
 * @param config.httpPort         (optional, default 80)
 * @param config.httpsPort        (optional, default 443)
 * @param config.enableDashboard  (optional, default true)
 * @param config.dashboardPort    (optional, default Defaults.TRAEFIK_DASHBOARD_PORT = 8080)
 * @param config.acmeEmail        (optional) enables Let's Encrypt TLS resolver on :443
 *
 * Example:
 *   traefikSetup(slaveLabel: 'slave-01', network: 'traefik-net', acmeEmail: 'ops@example.com')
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
    def acmeEmail = config.acmeEmail

    def run = {
        echo "=== traefikSetup ==="
        echo "Traefik image : ${traefikImage}"
        echo "Network       : ${network}"
        echo "Container     : ${containerName}"
        echo "HTTP port     : ${httpPort} (entrypoint: web)"
        echo "HTTPS port    : ${httpsPort} (entrypoint: websecure)"
        echo "Dashboard     : ${enableDashboard} (:${dashboardPort})"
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

        // 2. Start traefik container if not already running
        def running = sh(script: "docker ps -q -f \"name=^/${containerName}\$\" -f \"name=^${containerName}\$\" | grep -q .", returnStatus: true)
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
            if (enableDashboard) {
                cmd.add("-p ${dashboardPort}:8080")
            }
            if (acmeEmail) {
                cmd.add("-v traefik-letsencrypt:/letsencrypt")
            }
            cmd.add("-v /var/run/docker.sock:/var/run/docker.sock:ro")
            cmd.add("\"${traefikImage}\"")
            cmd.add("--api.insecure=${enableDashboard}")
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

            sh cmd.join(' \\\n    ')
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
