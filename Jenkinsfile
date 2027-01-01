pipeline {
    agent { label 'backend' }

    tools {
        jdk 'jdk25'
    }

    options {
        skipDefaultCheckout(true)
        timestamps()
        disableConcurrentBuilds()
        timeout(time: 45, unit: 'MINUTES')
    }

    environment {
        // TP-99: the Deploy stage was paused from 2026-12-20 to 2027-01-01, while the phase 1 audits
        // were open. 'false' pauses it again (in a PR, docs/ops/deploy.md, "Jenkins").
        AUTO_DEPLOY = 'true'
    }

    stages {
        stage('Checkout') {
            steps {
                checkout scm
            }
        }

        stage('Secret Scan') {
            steps {
                sh '''#!/usr/bin/env bash
                    set -euo pipefail

                    # Branch builds (main) have no CHANGE_TARGET: with set -u it must have a default.
                    if [ -n "${CHANGE_TARGET:-}" ]; then
                        git fetch --no-tags origin \
                          "+refs/heads/${CHANGE_TARGET}:refs/remotes/origin/${CHANGE_TARGET}"
                        RANGE="origin/${CHANGE_TARGET}..HEAD"
                    else
                        RANGE="HEAD"
                    fi

                    gitleaks git \
                      --no-banner \
                      --redact \
                      --log-opts="$RANGE" \
                      .
                '''
            }
        }

        stage('Validate PR') {
            when {
                changeRequest()
            }
            steps {
                script {
                    if (env.CHANGE_AUTHOR == 'dependabot[bot]' ||
                        env.CHANGE_BRANCH?.startsWith('dependabot/')) {
                        echo 'Dependabot PR: naming check skipped.'
                    } else {
                        def types = 'feat|fix|docs|chore|test|build|ci|refactor|perf'

                        def branchPattern =
                            "^(${types})/TP-[0-9]+-[A-Za-z0-9]+(-[A-Za-z0-9]+)*\$"

                        def titlePattern =
                            "^(${types})(\\([a-z0-9-]+\\))?: TP-[0-9]+ .+\$"

                        if (!(env.CHANGE_BRANCH ==~ branchPattern)) {
                            error "Invalid PR branch name: ${env.CHANGE_BRANCH}"
                        }

                        if (!env.CHANGE_TITLE ||
                            !(env.CHANGE_TITLE ==~ titlePattern)) {
                            error "Invalid PR title: ${env.CHANGE_TITLE}"
                        }

                        echo 'PR branch and title are valid.'
                    }
                }
            }
        }

        stage('Detect Changed Modules') {
            steps {
                script {
                    def allModules = [
                        'booking',
                        'catalog',
                        'discovery',
                        'gateway',
                        'payment',
                        'travel',
                        'user'
                    ]

                    if (env.CHANGE_ID) {
                        if (!env.CHANGE_TARGET) {
                            error 'CHANGE_TARGET is missing for this PR.'
                        }

                        sh '''
                            git fetch --no-tags origin \
                              "+refs/heads/${CHANGE_TARGET}:refs/remotes/origin/${CHANGE_TARGET}"
                        '''

                        def changedFiles = sh(
                            script: 'git diff --name-only "origin/${CHANGE_TARGET}...HEAD"',
                            returnStdout: true
                        ).trim().readLines()

                        def sharedChanged = changedFiles.any { file ->
                            file == 'Jenkinsfile' ||
                            file.startsWith('backend/Dockerfile')
                        }

                        def frontendChanged = changedFiles.any { file ->
                            file.startsWith('frontend/') ||
                            file == 'Jenkinsfile'
                        }

                        def changedModules = sharedChanged
                            ? allModules
                            : allModules.findAll { module ->
                                changedFiles.any { file ->
                                    file.startsWith("backend/${module}/")
                                }
                            }

                        env.CHANGED_MODULES = changedModules.join(',')
                        env.FRONTEND_CHANGED = frontendChanged.toString()

                        echo "Changed backend modules: ${env.CHANGED_MODULES ?: 'none'}"
                        echo "Frontend changed: ${env.FRONTEND_CHANGED}"
                    } else {
                        env.CHANGED_MODULES = allModules.join(',')
                        env.FRONTEND_CHANGED = 'true'

                        echo 'Non-PR build: checking all backend and frontend modules.'
                    }
                }
            }
        }

        stage('Backend Build and Test') {
            when {
                expression {
                    return !!env.CHANGED_MODULES?.trim()
                }
            }
            steps {
                script {
                    def modules = env.CHANGED_MODULES
                        .split(',')
                        .findAll { it }

                    def batches = modules.collate(2)

                    batches.eachWithIndex { batch, index ->
                        echo "Running backend batch ${index + 1}: ${batch}"

                        def parallelBuilds = [:]

                        batch.each { module ->
                            def moduleName = module

                            parallelBuilds[moduleName] = {
                                dir("backend/${moduleName}") {
                                    echo "Building ${moduleName}"

                                    sh '''#!/usr/bin/env bash
                                        set -euo pipefail

                                        ./mvnw -B -ntp clean verify 2>&1 | tee build.log

                                        if grep -E '^\\[WARNING\\]' build.log |
                                           grep -vFf ../../ci/allowed-warnings.txt; then
                                            echo "Unapproved Maven warnings detected."
                                            exit 1
                                        fi
                                    '''
                                }
                            }
                        }

                        parallel parallelBuilds
                    }
                }
            }
        }

        stage('SonarQube Analysis and Quality Gate') {
            when {
                expression {
                    return !!env.CHANGED_MODULES?.trim()
                }
            }
            steps {
                script {
                    def modules = env.CHANGED_MODULES
                        .split(',')
                        .findAll { it }

                    modules.each { module ->
                        def moduleName = module
                        def projectKey = "travel-plan-${moduleName}"

                        echo "Starting SonarQube analysis for ${moduleName}"

                        def pullRequestArgs = ''

                        if (env.CHANGE_ID) {
                            pullRequestArgs = """
                                -Dsonar.pullrequest.key=${env.CHANGE_ID}
                                -Dsonar.pullrequest.branch=${env.CHANGE_BRANCH}
                                -Dsonar.pullrequest.base=${env.CHANGE_TARGET}
                            """.stripIndent().trim().replace('\n', ' ')
                        }

                        withSonarQubeEnv(
                            installationName: 'sonarqube',
                            credentialsId: 'sonar-travel-plan'
                        ) {
                            dir("backend/${moduleName}") {
                                sh """
                                    ./mvnw -B -ntp \
                                      org.sonarsource.scanner.maven:sonar-maven-plugin:5.9.0.7382:sonar \
                                      -Dsonar.projectKey=${projectKey} \
                                      -Dsonar.coverage.jacoco.xmlReportPaths=target/site/jacoco/jacoco.xml \
                                      ${pullRequestArgs}
                                """
                            }
                        }

                        checkQualityGate(moduleName, projectKey)
                    }
                }
            }
        }

        stage('Frontend CI') {
            agent {
                label 'frontend'
            }
            when {
                beforeAgent true
                expression {
                    return env.FRONTEND_CHANGED == 'true'
                }
            }
            steps {
                checkout scm

                dir('frontend') {
                    sh '''#!/usr/bin/env bash
                        set -euo pipefail

                        echo "Node.js: $(node --version)"
                        echo "npm: $(npm --version)"

                        npm ci
                        npm run lint
                        npm run format:check
                        npm test -- --watch=false
                        npm run build
                    '''
                }

                script {
                    withSonarQubeEnv(
                        installationName: 'sonarqube',
                        credentialsId: 'sonar-travel-plan'
                    ) {
                        dir('frontend') {
                            sh '''#!/usr/bin/env bash
                                set -euo pipefail

                                PR_ARGS=""

                                # Branch builds (main) have no CHANGE_ID: with set -u it must have a default.
                                if [ -n "${CHANGE_ID:-}" ]; then
                                    PR_ARGS="
                                      -Dsonar.pullrequest.key=$CHANGE_ID
                                      -Dsonar.pullrequest.branch=$CHANGE_BRANCH
                                      -Dsonar.pullrequest.base=$CHANGE_TARGET
                                    "
                                fi

                                SONAR_SCANNER_SKIP_JRE_PROVISIONING=true \
                                npx --yes @sonar/scan@5.1.0 \
                                  -Dsonar.projectKey=travel-plan-web \
                                  -Dsonar.sources=src \
                                  -Dsonar.tests=src \
                                  -Dsonar.test.inclusions="**/*.spec.ts" \
                                  -Dsonar.exclusions="**/*.spec.ts" \
                                  -Dsonar.javascript.lcov.reportPaths=coverage/admin-dashboard/lcov.info \
                                  $PR_ARGS
                            '''
                        }
                    }

                    checkQualityGate('web', 'travel-plan-web')
                }
            }
        }

        // Runs only when AUTO_DEPLOY is 'true', at the top of this file. It was paused from
        // 2026-12-20 to 2027-01-01 (TP-99); 'false' pauses it again.
        // TP-25: deploy every green build of main to the server (docs/ops/deploy.md, "Jenkins").
        // PR builds never deploy. disableConcurrentBuilds() stops two Jenkins builds overlapping
        // (not a deploy run by hand from a laptop at the same time: known limit in deploy.md).
        // Jenkins has no Vault access: it only needs the deploy SSH key.
        stage('Deploy') {
            when {
                branch 'main'
                environment name: 'AUTO_DEPLOY', value: 'true'
            }
            steps {
                withCredentials([
                    sshUserPrivateKey(
                        credentialsId: 'travel-plan-deploy-ssh',
                        keyFileVariable: 'DEPLOY_KEY'
                    )
                ]) {
                    sh 'scripts/ci-deploy.sh'
                }
            }
        }
    }

    post {
        always {
            junit(
                testResults: 'backend/*/target/surefire-reports/TEST-*.xml',
                allowEmptyResults: true
            )

            archiveArtifacts(
                artifacts: 'backend/*/target/site/jacoco/**',
                allowEmptyArchive: true
            )
        }

        cleanup {
            cleanWs()
        }
    }
}

/**
 * Waits for the quality gate of the Sonar analysis this build just ran and fails the build
 * when it is not OK. The direct link to the result goes to the log and to the build page.
 *
 * The link uses the public address on purpose: SONAR_HOST_URL (set by withSonarQubeEnv) is
 * the address Jenkins uses inside Docker, which does not open from a browser.
 * waitForQualityGate returns an object whose only field is `status` (sonar-scanner-jenkins
 * QGStatus); with abortPipeline: false it never fails by itself, so the check is here.
 */
def checkQualityGate(String label, String projectKey) {
    def sonarLink = "https://sonar.ayoubnachti.dev/dashboard?id=${projectKey}" +
        (env.CHANGE_ID ? "&pullRequest=${env.CHANGE_ID}" : "&branch=${env.BRANCH_NAME}")

    echo "Sonar ${label}: ${sonarLink}"
    // Added before waiting, so the link is on the build page even if the wait times out.
    currentBuild.description = (currentBuild.description ?: '') + "Sonar ${label}: ${sonarLink}\n"

    def gate
    timeout(time: 10, unit: 'MINUTES') {
        gate = waitForQualityGate(abortPipeline: false)
    }

    echo "Quality gate ${label}: ${gate.status} -> ${sonarLink}"
    if (gate.status != 'OK') {
        error("Quality gate ${gate.status}: ${sonarLink}")
    }
}
