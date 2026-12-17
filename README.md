# rtn-jenkins-lib

A **portable, dynamic, compact, and beginner-friendly Jenkins Shared Library** for **Jenkins Master–Slave CI/CD architecture**. Works on **any Jenkins cluster** with zero hardcoded personal credentials or tool IDs — auto-detecting project types, versions, ports, and Dockerfiles out of the box.

📚 **Full Documentation & Live `Jenkinsfile` Builder:** [**https://lib-jenkins.rotana-dev.me/**](https://lib-jenkins.rotana-dev.me/)

---

## Overview

> **Runs on any node:** None of the steps hardcode `'master'`. Steps 1–5 run on your **Build Node** (either `master` or a dedicated **Build Slave** like `build-slave-01`), Steps 6–7 run on your target **Deploy Slave**, and Step 8 runs on **Any Node**.

| # | Step | Typical Role | What It Does |
| :---: | :--- | :--- | :--- |
| 1 | `projectTypeScan` | Build Node *(Master / Slave)* | Auto-detects React/Vite, Next.js, Spring Boot (Maven/Gradle), or Static HTML; extracts `name` & `version` from project manifests. |
| 2 | `sonarScan` | Build Node *(Master / Slave)* | Runs Maven, Gradle, or `sonar-scanner` CLI dynamically + 8-minute Quality Gate check. |
| 3 | `dependencyScan` | Build Node *(Master / Slave)* | Runs OWASP Dependency-Check with 3-layer exclusions (`.owaspignore` + `excludes` list). |
| 4 | `dockerBuild` | Build Node *(Master / Slave)* | Auto-injects missing `.dockerignore`, Dockerfile template, & `nginx.conf`; tags image with project version. |
| 5 | `dockerPush` | Build Node *(Master / Slave)* | Secure `--password-stdin` login, namespace tagging, push, and safe `docker logout`. |
| 6 | `traefikSetup` | Deploy Node *(Slave)* | Idempotently bootstraps `traefik:latest` and `traefik-net` on a Slave node. |
| 7 | `dockerContainerRun` | Deploy Node *(Slave)* | Pulls public/private image on Slave, runs container with Traefik labels or direct host port, verifies health, and prunes images. |
| 8 | `telegramNotify` | Any Node *(Master / Slave)* | Sends HTML Telegram status alerts displaying the stage (`env.STAGE_NAME`) and executing node (`env.NODE_NAME`). |

---

## Architecture Flow

```text
Build Node (Master or Build Slave)               Deploy Slave Node (e.g. slave-01)
1. projectTypeScan() -> [name, version, port]             6. traefikSetup() (optional)
2. sonarScan()       -> 8m Quality Gate                       │
3. dependencyScan()  -> .owaspignore                          ▼
4. dockerBuild()     -> app:version              7. dockerContainerRun()
5. dockerPush()      ─────► DockerHub ─────────►    └─► Traefik (:80 / :443) ◄── Cloudflare DNS
```

---

## Jenkins Setup (One-Time)

1. **Install Plugins** (*Manage Jenkins → Plugins*):
   `Pipeline`, `Pipeline: Groovy Libraries`, `SonarQube Scanner`, and `OWASP Dependency-Check`.
2. **Configure Tools & Credentials**:
   Add your SonarQube Server, `sonar-scanner` CLI (for frontend/static projects), `OWASP Dependency-Check` tool, and credentials (Sonar token, DockerHub login, Telegram `chatId`/`botToken`, optional NVD API key, and optional Traefik dashboard login).
3. **Register Shared Library** (*Manage Jenkins → System → Global Trusted Pipeline Libraries*):
   - **Name**: `rtn-jenkins-lib`
   - **Default version**: `main`
   - **Retrieval method**: **Modern SCM (Git)** → `https://github.com/rotanaeav/rtn-jenkins-lib.git`

Then load the library on line 1 of any `Jenkinsfile`:

```groovy
@Library('rtn-jenkins-lib') _
```

---

## Quickstart `Jenkinsfile`

```groovy
@Library('rtn-jenkins-lib') _

def projectInfo = [:]
def pushedImage = ''

pipeline {
    agent { label 'master' }

    stages {
        stage('Detect Project') {
            steps {
                checkout scm
                script { projectInfo = projectTypeScan() }
            }
        }

        stage('Quality & Security') {
            steps {
                sonarScan(
                    installationName: 'SonarQube',
                    credentialsId: 'sonar-token',
                    toolName: 'sonar-scanner',
                    project: projectInfo
                )
                dependencyScan(toolName: 'OWASP Dependency-Check')
            }
        }

        stage('Build & Push') {
            steps {
                script {
                    def built = dockerBuild(project: projectInfo)
                    pushedImage = dockerPush(image: built, credentialsId: 'dockerhub')
                }
            }
        }

        stage('Deploy to Slave') {
            steps {
                script {
                    node('slave-01') {
                        traefikSetup()
                        dockerContainerRun(
                            image: pushedImage,
                            project: projectInfo,
                            domain: 'app.yourdomain.com'
                        )
                        telegramNotify(
                            credentialsId: 'telegram',
                            status: 'success',
                            project: projectInfo,
                            image: pushedImage,
                            url: 'http://app.yourdomain.com'
                        )
                    }
                }
            }
        }
    }
}
```

More complete pipeline templates are available in [`examples/Jenkinsfile.master-slave`](examples/Jenkinsfile.master-slave) and [`examples/Jenkinsfile.choose-slave`](examples/Jenkinsfile.choose-slave).

---

## Quick Step Usage

> For all optional parameters, types, defaults, and advanced routing modes, visit the [**Full Documentation Reference**](https://lib-jenkins.rotana-dev.me/).

```groovy
// 1. Auto-detect stack, name, version, and default port (8888 Spring, 3000 Next.js, 80 React/HTML)
def projectInfo = projectTypeScan()

// 2. SonarQube analysis + Quality Gate webhook check
sonarScan(
    installationName: 'SonarQube',
    credentialsId: 'sonar-token',
    toolName: 'sonar-scanner',   // optional for Maven/Gradle projects
    project: projectInfo
)

// 3. OWASP Dependency-Check (merges built-in + repo .owaspignore + excludes list)
dependencyScan(
    toolName: 'OWASP Dependency-Check',
    excludes: ['**/test/**']
)

// 4. Build Docker image (uses project version as tag; OpenJDK Temurin LTS v21+ by default)
def builtImage = dockerBuild(project: projectInfo)

// 5. Push image securely to DockerHub (or custom registry via registry: 'ghcr.io')
def pushedImage = dockerPush(image: builtImage, credentialsId: 'dockerhub')

// 6. Bootstrap Traefik & 'traefik-net' on Slave (optional if Traefik already runs)
traefikSetup(slaveLabel: 'slave-01')
// Or serve Traefik dashboard on a domain with Jenkins Username/Password login (closes :8080):
// traefikSetup(slaveLabel: 'slave-01', dashboardDomain: 'traefik.yourdomain.com', dashboardCredentialsId: 'traefik-dashboard')

// 7. Pull & run container on Slave (supports domain, pathPrefix, or direct hostPort)
dockerContainerRun(
    slaveLabel: 'slave-01',
    image: pushedImage,
    project: projectInfo,
    domain: 'app.yourdomain.com' // or hostPort: 3010 without Traefik
)

// 8. Send stage & node-aware Telegram notification
telegramNotify(
    credentialsId: 'telegram',   // Username = chatId, Password = botToken
    status: 'success',
    project: projectInfo,
    image: pushedImage
)
```

---

## Supported Stacks & Global Defaults

| Detected Stack | Trigger File | Built-in Template | Default Base Images | Default Port |
| :--- | :--- | :--- | :--- | :---: |
| **Spring Boot (Maven)** | `pom.xml` | `spring-maven.Dockerfile` | `maven:latest` → `eclipse-temurin:latest` | `8888` |
| **Spring Boot (Gradle)** | `build.gradle(.kts)` | `spring-gradle.Dockerfile` | `gradle:latest` → `eclipse-temurin:latest` | `8888` |
| **Next.js** | `package.json` + Next | `nextjs.Dockerfile` | `node:alpine` | `3000` |
| **React / Vite** | `package.json` | `react.Dockerfile` | `node:alpine` → `nginx:alpine-slim` | `80` |
| **Static HTML/CSS/JS** | `index.html` | `static.Dockerfile` | `nginx:alpine-slim` | `80` |

All defaults live in [`src/utils/config/Defaults.groovy`](src/utils/config/Defaults.groovy) and can be overridden via step arguments (for example `javaImage: 'ghcr.io/graalvm/jdk-community:21'` or `traefikNetwork: 'custom-net'`).

---

## Contributing

Please consume `rtn-jenkins-lib` directly via `@Library('rtn-jenkins-lib') _` rather than copying and modifying files privately. To fix a bug or propose an enhancement:

1. **Fork** this repository on GitHub and create a feature branch.
2. Keep the library dependency-light (`JsonSlurperClassic` / pure Groovy; pair any new `vars/<step>.groovy` with a matching `vars/<step>.txt` and docs update).
3. Open a **Pull Request** back to this repository so everyone benefits.

## License

Copyright (c) 2026 **Rotana Eav**.

Licensed under the [Mozilla Public License 2.0 (MPL-2.0)](LICENSE). You may freely use this library in any pipeline or project; any modifications to this library's source files must retain copyright attribution and be shared under MPL-2.0.

---

© Rotana Eav
