#!/usr/bin/env groovy

pipeline {
  agent any

  environment {
    NPM_TOKEN = credentials('npm-public-token')
    TIPTAP_PRO_TOKEN = credentials('tiptap-pro-token')
    NPM_PUBLIC_TOKEN = credentials('npm-public-token')
    X_DOCKER_NPM_TOKEN = credentials('x-docker-npm-token')

  }

  stages {
    stage("Initialization") {
      when {
        environment name: 'RENAME_BUILDS', value: 'true'
      }
      steps {
        script {
          sh './build.sh $BUILD_SH_EXTRA_PARAM init'
          def version = sh(returnStdout: true, script: 'docker run --rm -u `id -u`:`id -g` --env MAVEN_CONFIG=/var/maven/.m2 -w /usr/src/maven -v ./:/usr/src/maven -v ~/.m2:/var/maven/.m2  opendigitaleducation/mvn-java8-node20:latest mvn -Duser.home=/var/maven help:evaluate -Dexpression=project.version -DforceStdout -q')
          buildName "${env.GIT_BRANCH.replace("origin/", "")}@${version}"
        }
      }
    }
    stage('Build') {
      steps {
        checkout scm
        sh './build.sh $BUILD_SH_EXTRA_PARAM init clean install'
      }
    }
    stage('Test') {
      steps {
        script {
          sh 'sleep 6'
/*            try {
            sh './build.sh $BUILD_SH_EXTRA_PARAM test'
          } catch (err) {
          }*/
        }
      }
    }
    stage('Publish') {
      steps {
        // The build fails, but goes on to Publish Nexus : the npm clients that reached npmjs must reach Nexus too, even when
        // the step failed after them
        catchError(buildResult: 'FAILURE', stageResult: 'FAILURE') {
          sh "DRY_RUN=false ./build.sh \$BUILD_SH_EXTRA_PARAM publish"
        }
      }
    }
    // The npm clients on Nexus too (ENABLING-1461), the versions that Publish put on npmjs. A failure leaves the build UNSTABLE :
    // they are on npmjs already. The credentials are only read here. Temporary, until the cut-over of npmjs (ENABLING-1458).
    stage('Publish Nexus') {
      steps {
        catchError(buildResult: 'UNSTABLE', stageResult: 'FAILURE') {
          withCredentials([usernamePassword(credentialsId: 'nexus-npm-publish', usernameVariable: 'NEXUS_NPM_USR', passwordVariable: 'NEXUS_NPM_PSW')]) {
            // set +x : the log must never show the credentials
            sh '''
              set +x
              export NEXUS_NPM_AUTH=$(printf "%s:%s" "$NEXUS_NPM_USR" "$NEXUS_NPM_PSW" | base64 | tr -d "\\n")
              ./build.sh $BUILD_SH_EXTRA_PARAM publishNexusNpm
            '''
          }
        }
      }
    }
    stage('Image') {
      // Publish no longer stops the pipeline when it fails : no image then
      when {
        expression { currentBuild.currentResult != 'FAILURE' }
      }
      steps {
        sh "./edifice image --rebuild=false probes broker-parent"
      }
    }

  }
  post {
    cleanup {
      sh 'docker compose down'
    }
  }
}

