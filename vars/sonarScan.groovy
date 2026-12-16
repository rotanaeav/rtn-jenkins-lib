import utils.config.Defaults

/**
 * sonarScan
 * =========
 * Dynamic SonarQube analysis for rtn-jenkins-lib.
 *
 * Runs Maven, Gradle, or the sonar-scanner CLI automatically using the detected
 * project version, with an 8-minute Quality Gate webhook check enabled by default.
 *
 * GroovyDoc
 * ---------
 * @param config.installationName (required) Jenkins SonarQube Server installation name
 * @param config.credentialsId    (required) Sonar token credential ID
 * @param config.toolName         (required when project.sonarMode == 'cli') sonar-scanner tool name
 * @param config.project          (optional) Map returned by projectTypeScan
 * @param config.projectKey       (optional, default project.name ?: env.JOB_BASE_NAME)
 * @param config.projectName      (optional, default projectKey)
 * @param config.projectVersion   (optional, default project.version ?: Defaults.FALLBACK_VERSION)
 * @param config.sources          (optional, default '.')
 * @param config.extraArgs        (optional, default '')
 * @param config.waitQualityGate  (optional, default Defaults.WAIT_QUALITY_GATE = true)
 * @param config.timeoutMinutes   (optional, default Defaults.QUALITY_GATE_TIMEOUT = 8)
 *
 * Example:
 *   sonarScan(installationName: 'SonarQube', credentialsId: 'sonar-token',
 *             toolName: 'sonar-scanner', project: project)
 */

def call(Map config = [:]) {
    def installationName = config.installationName
    def credentialsId = config.credentialsId
    def toolName = config.toolName

    if (!installationName) {
        error "sonarScan: installationName is required (Jenkins SonarQube Server name)."
    }
    if (!credentialsId) {
        error "sonarScan: credentialsId is required (Sonar token credential ID)."
    }

    def project = config.project
    def sonarMode = project?.sonarMode ?: 'cli'

    if (sonarMode == 'cli' && !toolName) {
        error "sonarScan: toolName is required when sonarMode == 'cli' (sonar-scanner Jenkins tool)."
    }

    def projectKey = config.projectKey ?: project?.name ?: env.JOB_BASE_NAME ?: 'app'
    def projectName = config.projectName ?: projectKey
    def projectVersion = config.projectVersion ?: project?.version ?: Defaults.FALLBACK_VERSION
    def sources = config.sources ?: '.'
    def extraArgs = config.extraArgs ?: ''
    def waitQualityGate = config.waitQualityGate != null ? config.waitQualityGate : Defaults.WAIT_QUALITY_GATE
    def timeoutMinutes = config.timeoutMinutes ?: Defaults.QUALITY_GATE_TIMEOUT

    def exclusions = '**/node_modules/**,**/.next/**,**/dist/**,**/build/**,**/target/**'

    withSonarQubeEnv(installationName: installationName, credentialsId: credentialsId) {
        echo "=== sonarScan (${sonarMode}) ==="
        echo "Project key    : ${projectKey}"
        echo "Project name   : ${projectName}"
        echo "Project version: ${projectVersion}"
        echo "Sources        : ${sources}"
        echo "Executing node : ${env.NODE_NAME}"

        if (sonarMode == 'maven') {
            sh """
                MVN_CMD="mvn"
                if [ -x ./mvnw ]; then MVN_CMD="./mvnw"; fi
                "\$MVN_CMD" sonar:sonar \
                    "-Dsonar.projectKey=${projectKey}" \
                    "-Dsonar.projectName=${projectName}" \
                    "-Dsonar.projectVersion=${projectVersion}" \
                    ${extraArgs}
            """
        } else if (sonarMode == 'gradle') {
            sh """
                GRADLE_CMD="gradle"
                if [ -x ./gradlew ]; then GRADLE_CMD="./gradlew"; fi
                "\$GRADLE_CMD" sonar \
                    "-Dsonar.projectKey=${projectKey}" \
                    "-Dsonar.projectName=${projectName}" \
                    "-Dsonar.projectVersion=${projectVersion}" \
                    ${extraArgs}
            """
        } else {
            def scannerHome = tool(toolName)
            if (!scannerHome) {
                error "sonarScan: could not resolve sonar-scanner tool '${toolName}'. " +
                      "Configure it under Jenkins Global Tool Configuration."
            }
            sh """
                "${scannerHome}/bin/sonar-scanner" \
                    "-Dsonar.projectKey=${projectKey}" \
                    "-Dsonar.projectName=${projectName}" \
                    "-Dsonar.projectVersion=${projectVersion}" \
                    "-Dsonar.sources=${sources}" \
                    "-Dsonar.exclusions=${exclusions}" \
                    ${extraArgs}
            """
        }
    }

    // Per Jenkins SonarQube plugin docs, waitForQualityGate must run AFTER withSonarQubeEnv exits
    if (waitQualityGate) {
        echo "Waiting for SonarQube Quality Gate (timeout: ${timeoutMinutes} min)..."
        def qg
        timeout(time: timeoutMinutes, unit: 'MINUTES') {
            qg = waitForQualityGate()
        }
        if (qg.status != 'OK') {
            error "SonarQube Quality Gate failed with status: ${qg.status}"
        }
        echo "SonarQube Quality Gate passed: ${qg.status}"
    }
}
