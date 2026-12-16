/**
 * projectTypeScan
 * ===============
 * Dynamic project & version detection for rtn-jenkins-lib.
 *
 * Auto-detects React/Vite, Next.js, Spring Boot (Maven), Spring Boot (Gradle),
 * and Pure HTML/CSS/JS projects, and parses the project's name and version
 * directly from package.json, pom.xml, or build.gradle(.kts).
 *
 * GroovyDoc
 * ---------
 * @param config.name      (optional) override detected project name
 * @param config.version   (optional) override detected project version
 * @param config.allowUnknown (boolean, default false) - fail when type == 'unknown'
 * @return Map with keys: type, label, template, defaultPort, sonarMode,
 *         requiresNginxConf, name, version, dockerTag
 *
 * Example:
 *   def project = projectTypeScan()
 *   echo "Detected ${project.type} -> ${project.name}:${project.version} (port ${project.defaultPort})"
 */

def call(Map config = [:]) {
    def scanner = new utils.scanner.ProjectTypeScanner(this)
    def project = scanner.scan(config)

    echo "=== projectTypeScan ==="
    echo "Project type : ${project.label} (${project.type})"
    echo "Project name : ${project.name}"
    echo "Project version: ${project.version}"
    echo "Docker tag   : ${project.dockerTag}"
    echo "Container port: ${project.defaultPort}"
    echo "Sonar mode   : ${project.sonarMode}"
    echo "Nginx conf   : ${project.requiresNginxConf}"
    echo "Executing node: ${env.NODE_NAME}"

    if (project.type == 'unknown' && !(config.allowUnknown ?: false)) {
        error "projectTypeScan: could not detect project type. " +
              "Set allowUnknown: true to proceed anyway, or add a supported manifest " +
              "(pom.xml, build.gradle(*.kts), package.json, index.html)."
    }

    return project
}
