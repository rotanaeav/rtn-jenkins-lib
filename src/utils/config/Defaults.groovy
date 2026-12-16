package utils.config

/**
 * Single global constants class for rtn-jenkins-lib.
 *
 * Zero personal credential or tool names are hardcoded here. Every value is
 * overridable via the step `Map config` passed to each vars/* step.
 *
 * eclipse-temurin:latest is the official, stable latest-LTS OpenJDK image (v21+);
 * callers can override javaImage (e.g. 'ghcr.io/graalvm/jdk-community:21') when
 * calling dockerBuild.
 */
class Defaults implements Serializable {

    // Default Base Docker Images
    static final String NODE_IMAGE      = 'node:alpine'
    static final String NGINX_IMAGE     = 'nginx:alpine-slim'
    static final String MAVEN_IMAGE     = 'maven:latest'
    static final String GRADLE_IMAGE    = 'gradle:latest'
    static final String JAVA_IMAGE      = 'eclipse-temurin:latest'
    static final String TRAEFIK_IMAGE   = 'traefik:latest'

    // Fallback metadata when a project has no version file (overridable via args)
    static final String FALLBACK_VERSION  = '1.0.0'

    // Default Internal Container Ports
    static final int PORT_WEB_STATIC   = 80
    static final int PORT_NEXTJS       = 3000
    static final int PORT_SPRING       = 8888

    // SonarQube & OWASP Defaults
    static final boolean WAIT_QUALITY_GATE  = true
    static final int QUALITY_GATE_TIMEOUT   = 8 // minutes
    static final String OWASP_FORMAT        = 'ALL'
    static final String SCAN_PATH           = '.'
    static final String OWASP_IGNORE_FILE   = '.owaspignore'

    // Traefik & Deployment Defaults
    static final String TRAEFIK_NETWORK     = 'traefik-net'
    static final String TRAEFIK_CONTAINER   = 'traefik'
    static final int TRAEFIK_DASHBOARD_PORT = 8080
}
