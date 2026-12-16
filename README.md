# rtn-jenkins-lib

A **portable, dynamic, compact, and beginner-friendly Jenkins Shared Library**
for **Jenkins Master–Slave architecture**. Works on **any Jenkins cluster**
without personal hardcoded credential or tool IDs — everything is passed in via
step configuration or Jenkins credentials/tool configuration.

## Capabilities

| # | Step | What it does |
|---|------|--------------|
| 1 | `projectTypeScan` | Auto-detects React/Vite, Next.js, Spring Boot (Maven/Gradle), or static HTML; parses name & version from `package.json`, `pom.xml`, or `build.gradle(.kts)`. |
| 2 | `sonarScan` | Runs Maven/Gradle/sonar-scanner SonarQube analysis with an 8-minute Quality Gate check. |
| 3 | `dependencyScan` | OWASP Dependency-Check with a 3-layer exclude mechanism. |
| 4 | `dockerBuild` | Auto-injects `.dockerignore`, Dockerfile template, `nginx.conf`; tags with project version; base images overridable. |
| 5 | `dockerPush` | Secure push via `--password-stdin`; tags, pushes, logs out; returns image ref. |
| 6 | `traefikSetup` | Idempotent Traefik bootstrap on a Slave node. |
| 7 | `dockerContainerRun` | Master → Slave deployment: pull, run with Traefik labels or host port mapping, verify, prune. |
| 8 | `telegramNotify` | HTML Telegram notifications with node name (`env.NODE_NAME`) and stage (`env.STAGE_NAME`). |

Every `vars/<step>.groovy` carries a `/** GroovyDoc */` header plus a companion
`vars/<step>.txt` for Jenkins' *Global Variables Reference*.

## Architecture & Traffic Flow

```text
Master / Build Node                              Slave Node (e.g. slave-01)
1. projectTypeScan()                                      6. traefikSetup() (opt.)
2. sonarScan() (8m QG)                                        |
3. dependencyScan() (.owaspignore)                             v
4. dockerBuild() (tag = version)     Pull image       7. dockerContainerRun()
5. dockerPush()  ---------------->  --------------->  Container w/ Traefik labels
                                          DockerHub                            Traefik :80/:433  <-- Cloudflare *.yourdomain.com -> Slave IP
```

## Repository Layout

```
rtn-jenkins-lib/
├── .gitignore
├── README.md
├── examples/
│   ├── Jenkinsfile.master-slave   # fixed slave label
│   └── Jenkinsfile.choose-slave   # interactive input dropdown for the slave
├── resources/
│   ├── docker/
│   │   ├── default.dockerignore
│   │   ├── react.Dockerfile
│   │   ├── nextjs.Dockerfile
│   │   ├── spring-maven.Dockerfile
│   │   ├── spring-gradle.Dockerfile
│   │   └── static.Dockerfile
│   ├── nginx/
│   │   └── default.conf
│   └── owasp/
│       └── .owaspignore
├── src/
│   ├── utils/config/
│   │   └── Defaults.groovy        # global overridable constants
│   └── utils/scanner/
│       └── ProjectTypeScanner.groovy
└── vars/
    ├── projectTypeScan.groovy/.txt
    ├── sonarScan.groovy/.txt
    ├── dependencyScan.groovy/.txt
    ├── dockerBuild.groovy/.txt
    ├── dockerPush.groovy/.txt
    ├── traefikSetup.groovy/.txt
    ├── dockerContainerRun.groovy/.txt
    └── telegramNotify.groovy/.txt
```

## Jenkins Setup

### 1. Required plugins

Install via **Manage Jenkins → Plugins → Available plugins**:

- Pipeline
- Pipeline: Shared Groovy Libraries
- SonarQube Scanner
- OWASP Dependency-Check
- (Telegram notifications use `curl` only — no plugin required.)

### 2. Global Tool Configuration

**Manage Jenkins → Tools (Global Tool Configuration)**:

| Tool | Installation name | Notes |
|------|-------------------|-------|
| SonarQube Server | `SonarQube` | Server URL + token |
| SonarQube Scanner | `sonar-scanner` | Only needed for `sonarMode == 'cli'` (React/Next/static) |
| OWASP Dependency-Check | `OWASP Dependency-Check` | The `toolName` passed to `dependencyScan` |

Maven/Gradle are auto-detected via `./mvnw`/`./gradlew` wrappers when present,
falling back to the `mvn`/`gradle` executables on the agent.

### 3. Credentials

**Manage Jenkins → Credentials → (global)**. No credential IDs are hardcoded in
the library — configure these and reference them in your Jenkinsfile:

| Credential ID | Kind | Purpose |
|---------------|------|---------|
| `sonar-token` | Secret Text | SonarQube token for `sonarScan` |
| `dockerhub` | Username password | DockerHub (or registry) login for `dockerPush` / private pull |
| `telegram` | Username password | `username = chatId`, `password = botToken` for `telegramNotify` |
| `nvd-api-key` | Secret Text | Optional NVD API key for `dependencyScan` |

You can change all IDs in your Jenkinsfile — nothing in `rtn-jenkins-lib`
assumes a particular name.

### 4. Register the Shared Library in Jenkins (Required One-Time Setup)

> **Important:** `@Library('rtn-jenkins-lib') _` does **not** work until you register this repository once in Jenkins System settings, because Jenkins needs to map the name `rtn-jenkins-lib` to its GitHub URL.

Go to **Manage Jenkins → System → Global Trusted Pipeline Libraries** and click **Add**:

1. **Name**: `rtn-jenkins-lib` *(must match the name used inside `@Library(...)`)*
2. **Default version**: `main` *(or a release tag like `v1.0.0`)*
3. **Allow default version to be overridden**: ✅ Checked *(lets pipelines use `@main` or `@v1.0.0`)*
4. **Retrieval method**: **Modern SCM** → **Git**
5. **Project Repository**: `https://github.com/rotanaeav/rtn-jenkins-lib.git`
6. Click **Save**.

### 5. Load & Use It in Any `Jenkinsfile`

Once registered in Step 4, add line 1 to any project's `Jenkinsfile` (the trailing `_` automatically loads **all 8 steps, `src/` classes, and `resources/` templates** at once):

```groovy
// Uses the 'Default version' configured in Manage Jenkins -> System:
@Library('rtn-jenkins-lib') _

// Or explicitly pin a branch or release tag (works even if Default version was left blank):
// @Library('rtn-jenkins-lib@main') _
```

> **Why Global Trusted Pipeline Libraries instead of dynamic `library(...)` URL loading?**
> Registering the library once under **Global Trusted Pipeline Libraries** marks it as **Trusted**, allowing internal Groovy helpers (such as `JsonSlurperClassic`) to run smoothly without triggering manual *In-process Script Approval* blocks on every pipeline job.

## Cloudflare DNS + Traefik Reverse Proxy

Traefik runs **on the Slave node** as a Docker container and routes traffic to
your app containers by Host/Path labels.

### One-time Cloudflare setup

1. In Cloudflare, create an **A record** `*.yourdomain.com` pointing at your
   Slave node's public IP (proxied = orange cloud, or DNS-only for testing).
2. Everything matching `*.yourdomain.com` now reaches the Slave, where Traefik
   listens on `:80`/`:443` and forwards to containers by label.

### Container vs System Traefik

- **Container Traefik (`traefikSetup`)** — `traefikSetup()` launches Traefik as a
  Docker container on the Slave connected to `traefik-net` (or any custom `network`
  name you pass), mounts `/var/run/docker.sock:ro`, and automatically routes to
  containers launched by `dockerContainerRun`.
- **System or Pre-Existing Docker Compose Traefik** — If Traefik is already running
  on the Slave (either via your own `docker-compose.yml` or as a host service with
  Traefik's Docker provider `providers.docker=true` enabled), simply skip
  `traefikSetup()` and pass matching `traefikNetwork` (default `'traefik-net'`)
  and `domain` to `dockerContainerRun(...)`.

### Zero-domain Traefik testing with `.nip.io` (or direct `hostPort`)

If you don't own a Cloudflare domain yet, you can still test **real Traefik domain
routing** for free using `.nip.io` (which resolves `<anything>.<slave-ip>.nip.io`
directly to `<slave-ip>`):

```groovy
dockerContainerRun(
    slaveLabel: 'slave-01',
    image: pushedImage,
    project: projectInfo,
    domain: "myapp.192.168.1.50.nip.io",   // replace 192.168.1.50 with your Slave IP
    traefikNetwork: 'traefik-net'          // defaults to 'traefik-net'; customizable
)
```

Or skip Traefik completely and expose a direct host port on the Slave IP:

```groovy
dockerContainerRun(
    slaveLabel: 'slave-01',
    image: pushedImage,
    project: projectInfo,
    hostPort: 3010
)
```

## Example Pipelines

- `examples/Jenkinsfile.master-slave` — fixed `slave-01` label; full flow from
  detection to Slack-grade Telegram notification on the chosen node.
- `examples/Jenkinsfile.choose-slave` — same flow with an `input` dropdown so
  the operator picks the Slave at runtime.

Both pipelines propagate the detected version automatically:
`package.json` / `pom.xml` → SonarQube `projectVersion` → DockerHub image tag.

## API Reference

### Defaults.groovy (`src/utils/config/Defaults.groovy`)

| Constant | Default | Meaning |
|----------|---------|---------|
| `NODE_IMAGE` | `node:alpine` | Default builder/runner image for Node projects |
| `NGINX_IMAGE` | `nginx:alpine-slim` | Default nginx image |
| `MAVEN_IMAGE` | `maven:latest` | Maven builder image |
| `GRADLE_IMAGE` | `gradle:latest` | Gradle builder image |
| `JAVA_IMAGE` | `eclipse-temurin:latest` | Official latest-LTS OpenJDK image (v21+) |
| `TRAEFIK_IMAGE` | `traefik:latest` | Traefik reverse proxy |
| `FALLBACK_VERSION` | `1.0.0` | Version when no manifest is found |
| `PORT_WEB_STATIC` | `80` | Static/React default port |
| `PORT_NEXTJS` | `3000` | Next.js default port |
| `PORT_SPRING` | `8888` | Spring Boot default port |
| `WAIT_QUALITY_GATE` | `true` | Wait for SonarQube Quality Gate |
| `QUALITY_GATE_TIMEOUT` | `8` | Minutes |
| `OWASP_FORMAT` | `ALL` | Dependency-Check report formats |
| `SCAN_PATH` | `.` | OWASP scan path |
| `OWASP_IGNORE_FILE` | `.owaspignore` | OWASP ignore file name |
| `TRAEFIK_NETWORK` | `traefik-net` | Docker network for Traefik apps |
| `TRAEFIK_CONTAINER` | `traefik` | Traefik container name |
| `TRAEFIK_DASHBOARD_PORT` | `8080` | Traefik dashboard port |

All values are overridable via the step `config` map.

### `eclipse-temurin:latest` vs GraalVM

`JAVA_IMAGE` defaults to `eclipse-temurin:latest`, the official, stable
latest-LTS OpenJDK image (v21+). For Spring Boot native images or a different
JDK, override `javaImage` in `dockerBuild`, e.g.

```groovy
dockerBuild(project: project, javaImage: 'ghcr.io/graalvm/jdk-community:21')
```

### 1. projectTypeScan

Returns `type`, `label`, `template`, `defaultPort`, `sonarMode`,
`requiresNginxConf`, `name`, `version`, `dockerTag`.

Detection order: `pom.xml` → `build.gradle(.kts)` → Next.js `package.json` →
`package.json` → `index.html` → unknown.

### 2. sonarScan

Required: `installationName`, `credentialsId`; `toolName` when `cli` mode.
Optional: `project`, `projectKey`, `projectName`, `projectVersion`, `sources`,
`extraArgs`, `waitQualityGate` (default true), `timeoutMinutes` (default 8).

### 3. dependencyScan

Required: `toolName`. Exclusions merge: built-in `resources/owasp/.owaspignore`,
workspace `.owaspignore`, `config.excludes`. Optional `nvdCredentialsId`,
`failOnCritical`, `suppressionFile`, `format`, `extraArgs`.

### 4. dockerBuild

Optional `project`, `imageName` (required), `imageTag`, `appendBuildNumber`,
`dockerfile`, `template`, `context`, `nodeImage`, `nginxImage`, `mavenImage`,
`gradleImage`, `javaImage`, `port`, `buildArgs`. Returns `image:tag`.

### 5. dockerPush

Required: `image`, `credentialsId`. Optional `registry` (default DockerHub).

### 6. traefikSetup

Optional `slaveLabel`, `traefikImage`, `network`, `containerName`, `httpPort`,
`httpsPort`, `enableDashboard`, `dashboardPort`, `acmeEmail`.

### 7. dockerContainerRun

Required: `image`. Optional `slaveLabel`, `credentialsId` (private repos),
`registry`, `containerName`, `project`, `containerPort`, `hostPort`, `domain`,
`pathPrefix`, `traefikNetwork`, `enableTls`, `envVars`, `extraRunArgs`,
`cleanupOldImages`.

### 8. telegramNotify

Auth via `credentialsId` (username=chatId, password=botToken) or `chatId` +
`tokenCredentialsId`/`token`. Message via `status`, `stage`, `nodeName`,
`project`, `image`, `url`, `note`.

### `.owaspignore` (`resources/owasp/.owaspignore`)

Default exclusions:

```
**/node_modules/**
**/.git/**
**/.next/**
**/.scannerwork/**
**/dist/**
**/build/**
**/target/**
```

Layers applied: built-in file → workspace `.owaspignore` → `config.excludes`.

## Master–Slave Troubleshooting Checklist

- **Docker socket on Slave** — `traefikSetup` needs `/var/run/docker.sock`
  accessible. On the Slave host: `sudo usermod -aG docker jenkins` (or the
  user Jenkins runs as), then restart Jenkins.
- **Slave labels** — ensure the Slave node carries the label referenced in
  `SLAVE_LABEL` / `node(...)`, e.g. `slave-01`.
- **SonarQube webhook URL** — for the Quality Gate to complete, Jenkins must be
  reachable from SonarQube at the webhook URL configured in SonarQube
  (Project → Administration → Webhooks). Use the Jenkins master URL, not
  `localhost`.
- **OWASP NVD API key** — the public NVD API is rate-limited; add
  `nvd-api-key` (Secret Text) for heavier projects.
- **Traefik dashboard** — `http://<slave-ip>:8080` when `enableDashboard: true`.
- **Container vs host ports** — use `domain`/`pathPrefix` + Traefik for
  port-80/443 routing, or `hostPort` for direct mapping.
- **Image pull on Slave** — private images need `credentialsId` so
  `dockerContainerRun` logs in, pulls, and logs out on the Slave node.
- **Versions propagate automatically** — check `package.json`/`pom.xml`
  versions if SonarQube or DockerHub tags look wrong.

## Contributing

Please consume `rtn-jenkins-lib` directly via `@Library('rtn-jenkins-lib') _` rather
than copying and modifying files privately. If you want to fix a bug or add an
enhancement:

1. **Fork** this repository on GitHub and create a feature branch.
2. Keep the library dependency-light (`JsonSlurperClassic` / pure Groovy; pair
   any new `vars/<step>.groovy` with a matching `vars/<step>.txt` and README entry).
3. Open a **Pull Request** back to this repository so everyone benefits.

## License

Copyright (c) 2026 **Rotana Eav**.

Licensed under the [Mozilla Public License 2.0 (MPL-2.0)](LICENSE). You may
freely use this library in any pipeline or project; any modifications to this
library's source files must retain copyright attribution and be shared under
MPL-2.0.

---

© Rotana Eav

