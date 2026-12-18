package utils.scanner

import utils.config.Defaults

/**
 * Dynamic project & version scanner for rtn-jenkins-lib.
 *
 * Auto-detects React/Vite, Next.js, Spring Boot (Maven), Spring Boot (Gradle),
 * and Pure HTML/CSS/JS projects, and parses the project's name and version
 * directly from package.json, pom.xml, or build.gradle(.kts).
 *
 * Uses only pure Groovy regex / JsonSlurperClassic on steps.readFile(...) so
 * no external Jenkins utility plugin is required.
 */
class ProjectTypeScanner implements Serializable {

    private final def steps

    ProjectTypeScanner(def steps) {
        this.steps = steps
    }

    /**
     * Scan the current Jenkins workspace and return a Map describing the project.
     *
     * @param overrides optional Map with name / version / type overrides
     * @return Map with keys: type, label, template, defaultPort, sonarMode,
     *         requiresNginxConf, name, version, dockerTag
     */
    Map scan(Map overrides = [:]) {
        def typeInfo = detectType()
        def detectedName = detectName(typeInfo.type)
        def detectedVersion = detectVersion(typeInfo.type)

        def rawName = (overrides.name ?: detectedName ?: steps.env.JOB_BASE_NAME ?: 'app') as String
        def name = normalizeProjectName(rawName)
        def version = (overrides.version ?: detectedVersion ?: Defaults.FALLBACK_VERSION) as String
        def dockerTag = sanitizeTag(version)

        return [
            type:              typeInfo.type,
            label:             typeInfo.label,
            template:          typeInfo.template,
            defaultPort:       typeInfo.defaultPort,
            sonarMode:         typeInfo.sonarMode,
            requiresNginxConf: typeInfo.requiresNginxConf,
            name:              name,
            version:           version,
            dockerTag:         dockerTag,
        ]
    }

    // -----------------------------------------------------------------------
    // Detection
    // -----------------------------------------------------------------------

    private Map detectType() {
        // 1. pom.xml exists -> Spring Boot (Maven)
        if (steps.fileExists('pom.xml')) {
            return [type: 'spring-maven', label: 'Spring Boot (Maven)',
                    template: 'spring-maven.Dockerfile', defaultPort: Defaults.PORT_SPRING,
                    sonarMode: 'maven', requiresNginxConf: false]
        }
        // 2. build.gradle / build.gradle.kts -> Spring Boot (Gradle)
        if (steps.fileExists('build.gradle') || steps.fileExists('build.gradle.kts')) {
            return [type: 'spring-gradle', label: 'Spring Boot (Gradle)',
                    template: 'spring-gradle.Dockerfile', defaultPort: Defaults.PORT_SPRING,
                    sonarMode: 'gradle', requiresNginxConf: false]
        }
        // 3. package.json with Next.js -> Next.js
        if (steps.fileExists('package.json')) {
            def pkgJsonText = steps.readFile('package.json')
            def pkg = parseJsonText(pkgJsonText, 'package.json')
            boolean isNext = (pkg?.scripts?.dev?.toString()?.contains('next') == true) ||
                    (pkg?.dependencies?.next != null) ||
                    (pkg?.devDependencies?.next != null) ||
                    steps.fileExists('next.config.js') ||
                    steps.fileExists('next.config.mjs') ||
                    steps.fileExists('next.config.ts') ||
                    pkgJsonText.contains('"next"')
            if (isNext) {
                return [type: 'nextjs', label: 'Next.js',
                        template: 'nextjs.Dockerfile', defaultPort: Defaults.PORT_NEXTJS,
                        sonarMode: 'cli', requiresNginxConf: false]
            }
            // 4. package.json -> React / Vite
            return [type: 'react', label: 'React / Vite',
                    template: 'react.Dockerfile', defaultPort: Defaults.PORT_WEB_STATIC,
                    sonarMode: 'cli', requiresNginxConf: true]
        }
        // 5. index.html / public/index.html -> Static HTML/CSS/JS
        if (steps.fileExists('index.html') || steps.fileExists('public/index.html')) {
            return [type: 'static-html', label: 'Static HTML/CSS/JS',
                    template: 'static.Dockerfile', defaultPort: Defaults.PORT_WEB_STATIC,
                    sonarMode: 'cli', requiresNginxConf: true]
        }
        // 6. Otherwise -> unknown
        return [type: 'unknown', label: 'Unknown Project', template: null,
                defaultPort: Defaults.PORT_WEB_STATIC, sonarMode: 'cli', requiresNginxConf: false]
    }

    // -----------------------------------------------------------------------
    // Name & version parsing
    // -----------------------------------------------------------------------

    private String detectName(String type) {
        switch (type) {
            case 'react':
            case 'nextjs':
                return parsePackageJsonName()
            case 'spring-maven':
                return parsePomArtifactId()
            case 'spring-gradle':
                return parseGradleName()
            default:
                return null
        }
    }

    private String detectVersion(String type) {
        switch (type) {
            case 'react':
            case 'nextjs':
                return parsePackageJsonVersion()
            case 'spring-maven':
                return parsePomVersion()
            case 'spring-gradle':
                return parseGradleVersion()
            default:
                return null
        }
    }

    // --- package.json ---

    private String parsePackageJsonName() {
        def pkg = parseJsonText(steps.readFile('package.json'), 'package.json')
        return pkg?.name?.toString()
    }

    private String parsePackageJsonVersion() {
        def pkg = parseJsonText(steps.readFile('package.json'), 'package.json')
        return pkg?.version?.toString()
    }

    // --- pom.xml (strips <parent> block first so the parent Spring Boot
    //     version / artifactId is not confused with the app's own) ---

    private String parsePomArtifactId() {
        def xml = steps.readFile('pom.xml')
        return firstMatch(stripParentBlock(xml), '<artifactId>([^<]+)</artifactId>')
    }

    private String parsePomVersion() {
        def xml = steps.readFile('pom.xml')
        return firstMatch(stripParentBlock(xml), '<version>([^<]+)</version>')
    }

    /**
     * Removes the first <parent>...</parent> block so the parent Spring Boot
     * coordinates are not mistaken for the application's own artifactId/version.
     */
    private String stripParentBlock(String xml) {
        def start = xml.indexOf('<parent>')
        def end = start >= 0 ? xml.indexOf('</parent>', start) : -1
        if (start >= 0 && end >= 0) {
            def tagLen = '</parent>'.length()
            return xml[0..<start] + xml[end + tagLen..-1]
        }
        return xml
    }

    // --- build.gradle / build.gradle.kts ---

    private String parseGradleName() {
        def settings = 'settings.gradle.kts'
        if (!steps.fileExists(settings)) {
            settings = 'settings.gradle'
        }
        if (steps.fileExists(settings)) {
            def text = steps.readFile(settings)
            return firstMatch(text, /rootProject\.name\s*=\s*['"]([^'"]+)['"]/)
        }
        return null
    }

    private String parseGradleVersion() {
        def gradleFile = 'build.gradle.kts'
        if (!steps.fileExists(gradleFile)) {
            gradleFile = 'build.gradle'
        }
        def text = steps.readFile(gradleFile)
        def matched = firstMatch(text, /version\s*=\s*['"]([^'"]+)['"]/)
        if (!matched) {
            matched = firstMatch(text, /version\s+['"]([^'"]+)['"]/)
        }
        return matched
    }

    // -----------------------------------------------------------------------
    // Helpers (no pipeline step calls inside pure string/regex helpers)
    // -----------------------------------------------------------------------

    private String firstMatch(String text, String regex) {
        if (!text) return null
        def matcher = java.util.regex.Pattern.compile(regex).matcher(text)
        return matcher.find() ? matcher.group(1).trim() : null
    }

    private Object parseJsonText(String rawJson, String label) {
        try {
            return new groovy.json.JsonSlurperClassic().parseText(rawJson)
        } catch (Exception e) {
            steps.echo("Warning: could not parse ${label}: ${e.message}")
            return [:]
        }
    }

    private String normalizeProjectName(String rawName) {
        // Handle scoped npm names like '@myorg/next-portal' -> 'myorg-next-portal'
        def cleaned = rawName.toString().trim().replaceFirst(/^@/, '').replace('/', '-')
        cleaned = cleaned.replaceAll(/[^a-zA-Z0-9._\-]/, '-').replaceAll(/^[.\-]+|[.\-]+$/, '')
        return cleaned.isEmpty() ? 'app' : cleaned
    }

    private String sanitizeTag(String version) {
        // Docker tags may contain letters, digits and _ . - (no '+'), and must not start with . or -.
        def tag = version.toString().replaceAll(/[^a-zA-Z0-9_.-]/, '-')
        tag = tag.replaceAll(/^[.\-]+|[.\-]+$/, '')
        return tag.isEmpty() ? 'latest' : tag
    }
}
