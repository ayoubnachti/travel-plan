// TP-8 smoke test: checks the CI server setup (agent-backend, jdk25 tool,
// Docker access, PR status check). NOT for merge: the PR is closed and the
// branch deleted after the check. The real pipeline comes with TP-7.
pipeline {
  agent { label 'backend' }
  tools { jdk 'jdk25' }
  options { timeout(time: 10, unit: 'MINUTES'); timestamps() }
  stages {
    stage('Toolchain') {
      steps {
        sh 'echo "JAVA_HOME=$JAVA_HOME"; java -version'
        sh 'cd backend/user && ./mvnw -v'
        sh 'docker version --format "docker server {{.Server.Version}}"'
      }
    }
  }
}
