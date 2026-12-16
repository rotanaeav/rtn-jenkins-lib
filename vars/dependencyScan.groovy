import utils.config.Defaults

/**
 * dependencyScan
 * ==============
 * OWASP Dependency-Check scan for rtn-jenkins-lib.
 *
 * Uses the Jenkins OWASP Dependency-Check Plugin with a 3-layer exclusion
 * mechanism:
 *   1. built-in libraryResource('owasp/.owaspignore')
 *   2. target repo .owaspignore (workspace file)
 *   3. Groovy config.excludes: [...] list
 *
 * GroovyDoc
 * ---------
 * @param config.toolName           (required) OWASP Dependency-Check tool installation name (no hardcoded default)
 * @param config.scanPath           (optional, default '.')
 * @param config.format             (optional, default 'ALL')
 * @param config.ignoreFile         (optional, default '.owaspignore')
 * @param config.useDefaultIgnore   (optional, default true)
 * @param config.excludes           (optional, default []) Groovy List of extra exclude patterns
 * @param config.suppressionFile    (optional, default 'owasp-suppressions.xml')
 * @param config.nvdCredentialsId   (optional) Secret Text credential ID for NVD API key
 * @param config.failOnCritical     (optional) Integer - fail build if critical count >= this
 * @param config.extraArgs          (optional, default '')
 *
 * Example:
 *   dependencyScan(toolName: 'OWASP Dependency-Check', excludes: ['**/test/**'],
 *                  failOnCritical: 5)
 */

def call(Map config = [:]) {
    def toolName = config.toolName
    if (!toolName) {
        error "dependencyScan: toolName is required (OWASP Dependency-Check Jenkins tool installation name)."
    }

    def scanPath = config.scanPath ?: Defaults.SCAN_PATH
    def format = config.format ?: Defaults.OWASP_FORMAT
    def ignoreFile = config.ignoreFile ?: Defaults.OWASP_IGNORE_FILE
    def useDefaultIgnore = config.useDefaultIgnore != null ? config.useDefaultIgnore : true
    def excludes = config.excludes ?: []
    def suppressionFile = config.suppressionFile ?: 'owasp-suppressions.xml'
    def nvdCredentialsId = config.nvdCredentialsId
    def failOnCritical = config.failOnCritical
    def extraArgs = config.extraArgs ?: ''

    // ---- 3-layer exclusion mechanism ----
    def patterns = new LinkedHashSet<String>()

    // 1. built-in libraryResource('owasp/.owaspignore')
    if (useDefaultIgnore) {
        def defaultIgnore = libraryResource('owasp/.owaspignore')
        if (defaultIgnore) {
            patterns.addAll(parseIgnoreFile(defaultIgnore))
        }
    }

    // 2. workspace ignoreFile, if present
    if (fileExists(ignoreFile)) {
        def workspaceIgnore = readFile(ignoreFile)
        patterns.addAll(parseIgnoreFile(workspaceIgnore))
    }

    // 3. config.excludes Groovy List
    excludes.each { p ->
        if (p) { patterns.add(p.toString().trim()) }
    }

    def excludeArgs = patterns.collect { "--exclude \"${it}\"" }.join(' ')

    def hasSuppression = fileExists(suppressionFile)
    def suppressionArg = hasSuppression ? "--suppression \"${suppressionFile}\"" : ''
    def nvdApiKeyArg = nvdCredentialsId ? '--nvdApiKey "$NVD_API_KEY"' : ''

    def additionalArguments = [
        "--scan \"${scanPath}\"",
        "--format ${format}",
        excludeArgs,
        suppressionArg,
        nvdApiKeyArg,
        extraArgs
    ].findAll { it }.join(' ')

    echo "=== dependencyScan ==="
    echo "Tool            : ${toolName}"
    echo "Scan path       : ${scanPath}"
    echo "Exclude patterns (${patterns.size()}): ${patterns}"
    echo "Suppression file: ${suppressionFile} ${hasSuppression ? '(found)' : '(not found)'}"
    echo "Executing node  : ${env.NODE_NAME}"

    if (nvdCredentialsId) {
        withCredentials([string(credentialsId: nvdCredentialsId, variable: 'NVD_API_KEY')]) {
            dependencyCheck(odcInstallation: toolName, additionalArguments: additionalArguments)
        }
    } else {
        dependencyCheck(odcInstallation: toolName, additionalArguments: additionalArguments)
    }

    // Publish results
    Map publisherArgs = [pattern: '**/dependency-check-report.xml']
    if (failOnCritical != null) {
        publisherArgs.failedTotalCritical = failOnCritical as Integer
    }
    dependencyCheckPublisher(publisherArgs)
}

/**
 * Strip # comments and blank lines from an ignore-file body, returning a list of patterns.
 */
private List<String> parseIgnoreFile(String body) {
    return (body ?: '').split(/\r?\n/).collect { line ->
        line = line.trim()
        def commentIdx = line.indexOf('#')
        if (commentIdx == 0) return null
        if (commentIdx > 0) line = line[0..<commentIdx]
        line = line.trim()
        return line.isEmpty() ? null : line
    }.findAll { it }
}
