// TP-53 smoke test: Gitleaks on agent-backend, Sonar analysis, quality gate via the
// signed SonarQube webhook. NOT for merge: PR closed and branch deleted after the check.
pipeline {
  agent { label 'backend' }
  tools { jdk 'jdk25' }
  options { timeout(time: 20, unit: 'MINUTES'); timestamps() }
  stages {
    stage('Gitleaks') {
      steps {
        sh 'gitleaks version && gitleaks git --no-banner --redact --exit-code 0 --verbose .'
      }
    }
    stage('Sonar analysis') {
      steps {
        dir('backend/user') {
          withSonarQubeEnv(installationName: 'sonarqube', credentialsId: 'sonar-travel-plan') {
            sh './mvnw -B -DskipTests verify org.sonarsource.scanner.maven:sonar-maven-plugin:5.9.0.7382:sonar -Dsonar.projectKey=travel-plan-user'
          }
        }
      }
    }
    stage('Quality gate') {
      steps {
        timeout(time: 5, unit: 'MINUTES') {
          script {
            def qg = waitForQualityGate abortPipeline: false
            echo "QUALITY GATE STATUS: ${qg.status}"
          }
        }
      }
    }
  }
}
