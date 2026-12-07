pipeline {
    agent { label 'backend' }

    tools {
        jdk 'jdk25'
    }

    options {
        skipDefaultCheckout(true)
        timestamps()
        disableConcurrentBuilds()
    }

    stages {
        stage('Checkout') {
            steps {
                checkout scm
            }
        }

        stage('Validate PR') {
            when {
                changeRequest()
            }
            steps {
                script {
                    def branchPattern =
                        /^(feat|fix|docs|chore)\/TP-[0-9]+-[a-z0-9]+(-[a-z0-9]+)*$/

                    def titlePattern =
                        /^(feat|fix|docs|chore)\([a-z0-9-]+\): TP-[0-9]+ .+$/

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

        stage('Detect Changed Modules') {
            steps {
                script {
                    def allModules = [
                        'booking',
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

                        def changedModules = allModules.findAll { module ->
                            changedFiles.any { file ->
                                file.startsWith("backend/${module}/")
                            }
                        }

                        env.CHANGED_MODULES = changedModules.join(',')

                        echo "Changed backend modules: ${env.CHANGED_MODULES ?: 'none'}"
                    } else {
                        env.CHANGED_MODULES = allModules.join(',')
                        echo 'Non-PR build: checking all backend modules.'
                    }
                }
            }
        }

        stage('Backend Build and Test') {
            when {
                expression {
                    return !env.CHANGED_MODULES?.trim()
                        ? false
                        : true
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

                                    sh '''
                                        chmod +x mvnw
                                        ./mvnw -B -ntp clean verify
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
                    return env.CHANGED_MODULES?.trim()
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

                        echo "Waiting for ${moduleName} Quality Gate"

                        timeout(time: 10, unit: 'MINUTES') {
                            waitForQualityGate(abortPipeline: true)
                        }
                    }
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
    }
}
