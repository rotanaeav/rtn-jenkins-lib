import utils.config.Defaults

/**
 * dockerBuild
 * ===========
 * Parameterized Docker build for rtn-jenkins-lib.
 *
 * Auto-injects .dockerignore, Dockerfile template, and nginx.conf only when
 * missing in the target repo; tags images with the detected project version;
 * supports full base image overrides.
 *
 * GroovyDoc
 * ---------
 * @param config.project           (optional) Map returned by projectTypeScan
 * @param config.imageName         (optional, default project.name) - required, sanitized to lowercase
 * @param config.imageTag          (optional, default project.dockerTag ?: project.version ?: Defaults.FALLBACK_VERSION)
 * @param config.appendBuildNumber (boolean, default false) - when true appends -${env.BUILD_NUMBER}
 * @param config.dockerfile        (optional, default 'Dockerfile')
 * @param config.template          (optional, default project.template)
 * @param config.context           (optional, default '.')
 * @param config.nodeImage         (optional, default Defaults.NODE_IMAGE)
 * @param config.nginxImage        (optional, default Defaults.NGINX_IMAGE)
 * @param config.mavenImage        (optional, default Defaults.MAVEN_IMAGE)
 * @param config.gradleImage       (optional, default Defaults.GRADLE_IMAGE)
 * @param config.javaImage         (optional, default Defaults.JAVA_IMAGE)
 * @param config.port              (optional, default project.defaultPort)
 * @param config.buildArgs         (optional, default [:]) extra --build-arg key/value Map
 * @return String built image reference "${imageName}:${finalTag}"
 *
 * Example:
 *   def image = dockerBuild(project: project, imageName: 'myapp', appendBuildNumber: true)
 */

def call(Map config = [:]) {
    def project = config.project

    // ---- image name (required, allow optional namespace/repo, strip invalid leading/trailing chars) ----
    def rawName = (config.imageName ?: project?.name ?: '') as String
    def imageName = sanitizeImageName(rawName)
    if (!imageName) {
        error "dockerBuild: imageName is required (pass imageName or project from projectTypeScan)."
    }

    // ---- image tag ----
    def detectedTag = config.imageTag
            ?: project?.dockerTag
            ?: project?.version
            ?: Defaults.FALLBACK_VERSION
    def finalTag = sanitizeImageTag(detectedTag.toString())
    if (config.appendBuildNumber && env.BUILD_NUMBER) {
        finalTag = "${finalTag}-${env.BUILD_NUMBER}"
    }

    // ---- template / files ----
    def dockerfile = config.dockerfile ?: 'Dockerfile'
    def template = config.template ?: project?.template
    def context = config.context ?: '.'

    // Base image overrides (defaulting to Defaults)
    def nodeImage = config.nodeImage ?: Defaults.NODE_IMAGE
    def nginxImage = config.nginxImage ?: Defaults.NGINX_IMAGE
    def mavenImage = config.mavenImage ?: Defaults.MAVEN_IMAGE
    def gradleImage = config.gradleImage ?: Defaults.GRADLE_IMAGE
    def javaImage = config.javaImage ?: Defaults.JAVA_IMAGE
    def port = config.port ?: project?.defaultPort ?: Defaults.PORT_WEB_STATIC

    def buildArgs = config.buildArgs ?: [:]

    // 1. .dockerignore (only when missing)
    if (!fileExists('.dockerignore')) {
        def content = libraryResource('docker/default.dockerignore')
        writeFile(file: '.dockerignore', text: content)
        echo "dockerBuild: wrote .dockerignore (missing in repo)"
    }

    // 2. Dockerfile from template (only when missing)
    if (!fileExists(dockerfile) && template) {
        def content = libraryResource("docker/${template}")
        writeFile(file: dockerfile, text: content)
        echo "dockerBuild: wrote ${dockerfile} from template ${template}"
    }

    if (!fileExists(dockerfile)) {
        error "dockerBuild: '${dockerfile}' was not found in workspace and no template was specified."
    }

    // 3. nginx.conf (only when missing and required)
    boolean needsNginx = (project?.requiresNginxConf == true)
            || (template in ['react.Dockerfile', 'static.Dockerfile'])
    if (needsNginx && !fileExists('nginx.conf')) {
        def content = libraryResource('nginx/default.conf')
        writeFile(file: 'nginx.conf', text: content)
        echo "dockerBuild: wrote nginx.conf (required for ${project?.type ?: template})"
    }

    // ---- build args ----
    def buildArgFlags = [
        "--build-arg \"NODE_IMAGE=${nodeImage}\"",
        "--build-arg \"NGINX_IMAGE=${nginxImage}\"",
        "--build-arg \"MAVEN_IMAGE=${mavenImage}\"",
        "--build-arg \"GRADLE_IMAGE=${gradleImage}\"",
        "--build-arg \"JAVA_IMAGE=${javaImage}\"",
        "--build-arg \"PORT=${port}\""
    ]
    buildArgs.each { k, v ->
        buildArgFlags.add("--build-arg \"${k}=${v}\"")
    }

    def buildArgString = buildArgFlags.join(' ')

    echo "=== dockerBuild ==="
    echo "Image name    : ${imageName}"
    echo "Image tag     : ${finalTag}"
    echo "Dockerfile    : ${dockerfile}"
    echo "Template      : ${template ?: '(repo Dockerfile)'}"
    echo "Context       : ${context}"
    echo "Port          : ${port}"
    echo "Executing node: ${env.NODE_NAME}"

    sh "docker build ${buildArgString} -t \"${imageName}:${finalTag}\" -f \"${dockerfile}\" \"${context}\""

    def imageRef = "${imageName}:${finalTag}"
    echo "dockerBuild: built ${imageRef}"
    return imageRef
}

private String sanitizeImageName(String raw) {
    if (!raw) return ''
    def cleaned = raw.trim().toLowerCase().replaceFirst(/^@/, '')
    // Preserve valid '/' separator if caller passed 'namespace/app', sanitize each segment
    def segments = cleaned.split('/').collect { seg ->
        seg.replaceAll(/[^a-z0-9._\-]/, '-').replaceAll(/^[._\-]+|[._\-]+$/, '')
    }.findAll { it }
    return segments.join('/')
}

private String sanitizeImageTag(String raw) {
    def cleaned = (raw ?: '').replaceAll(/[^a-zA-Z0-9_.\-]/, '-').replaceAll(/^[.\-]+|[.\-]+$/, '')
    return cleaned.isEmpty() ? 'latest' : cleaned
}
