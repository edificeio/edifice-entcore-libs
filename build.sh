#!/bin/bash

if [ ! -e node_modules ]
then
  mkdir node_modules
fi

# Set CI_OPTION to " -T " if running in CI environment
CI_OPTION=""
if [ ! -z "$CI" ] && [ "$CI" = "true" ]
then
  CI_OPTION=" -T "
fi

case `uname -s` in
  MINGW* | Darwin*)
    USER_UID=1000
    GROUP_UID=1000
    ;;
  *)
    if [ -z ${USER_UID:+x} ]
    then
      USER_UID=`id -u`
      GROUP_GID=`id -g`
    fi
esac

# If DEBUG env var is set to "true" then set -x to enable debug mode
if [ "$DEBUG" == "true" ]; then
	set -x
	EDIFICE_CLI_DEBUG_OPTION="--debug"
else
	EDIFICE_CLI_DEBUG_OPTION=""
fi

# build options
NO_DOCKER=""
SPRINGBOARD="recette"
MODULE=""
MVN_OPTS="-Duser.home=/var/maven -T 4"
for i in "$@"
do
case $i in
  --no-docker*)
    NO_DOCKER="true"
    MVN_OPTS=""
    shift
    ;;
  -s=*|--springboard=*)
    SPRINGBOARD="${i#*=}"
    shift
    ;;
  -m=*|--module=*)
    MODULE="${i#*=}"
    shift
    ;;
  *)
    ;;
esac
done

if [ "$MODULE" = "" ]; then
    GRADLE_OPTION=""
    NODE_OPTION=""
else
  GRADLE_OPTION=":$MODULE:"
  NODE_OPTION="--module $MODULE"
  if [ -e "$MODULE/backend" ]; then
    echo "BACKEND SUB-PROJECT $MODULE/backend DETECTED"
    MVN_OPTS="$MVN_OPTS --projects $MODULE/backend -am"
  else
    MVN_OPTS="$MVN_OPTS --projects $MODULE -am"
  fi
fi

#try jenkins branch name => then local git branch name => then jenkins params
echo "[buildNode] Get branch name from jenkins env..."
BRANCH_NAME=`echo $GIT_BRANCH | sed -e "s|origin/||g"`
if [ "$BRANCH_NAME" = "" ]; then
  echo "[buildNode] Get branch name from git..."
  BRANCH_NAME=`git branch | sed -n -e "s/^\* \(.*\)/\1/p"`
fi
if [ ! -z "$FRONT_TAG" ]; then
  echo "[buildNode] Get tag name from jenkins param... $FRONT_TAG"
  BRANCH_NAME="$FRONT_TAG"
fi
if [ "$BRANCH_NAME" = "" ]; then
  echo "[buildNode] Branch name should not be empty!"
  exit -1
fi

echo "======================"
echo "BRANCH_NAME = $BRANCH_NAME"
echo "======================"

init() {
  me=`id -u`:`id -g`
  echo "DEFAULT_DOCKER_USER=$me" > .env

    # If CLI_VERSION is empty set $cli_version to latest
  	if [ -z "$CLI_VERSION" ]; then
  		CLI_VERSION="latest"
  	fi
  	# Create a build.compose.yaml file from following template
  	cat <<EOF > build.compose.yaml
services:
  edifice-cli:
    image: opendigitaleducation/edifice-cli:$CLI_VERSION
    user: "$DEFAULT_DOCKER_USER"
EOF
  	# Copy /root/edifice from edifice-cli container to host machine
  	docker compose -f build.compose.yaml create edifice-cli
  	docker compose -f build.compose.yaml cp edifice-cli:/root/edifice ./edifice
  	docker compose -f build.compose.yaml rm -fsv edifice-cli
  	rm -f build.compose.yaml
  	chmod +x edifice
  	./edifice version $EDIFICE_CLI_DEBUG_OPTION
}

clean () {
  if [ "$NO_DOCKER" = "true" ] ; then
    mvn $MVN_OPTS clean
  else
    docker compose run --rm $USER_OPTION maven mvn $MVN_OPTS clean
  fi
}

install () {
  docker compose run $CI_OPTION --rm maven mvn $MVN_OPTS clean install -DskipTests
  buildBroker
}

buildBroker () {
  ./edifice install --all=false --clients=false --client-nest=true --client-node=true --client-vertx=true --back=false --project-type=entcore --client-python=false $EDIFICE_CLI_DEBUG_OPTION
}

test () {
  docker compose run $CI_OPTION --rm maven mvn $MVN_OPTS test
}

publish() {
  version=`docker compose run --rm maven mvn $MVN_OPTS help:evaluate -Dexpression=project.version -q -DforceStdout`
  level=`echo $version | cut -d'-' -f3`
  case "$level" in
    *SNAPSHOT) export nexusRepository='snapshots' ;;
    *)         export nexusRepository='releases' ;;
  esac

  docker compose run --rm  maven mvn $MVN_OPTS -DrepositoryId=ode-$nexusRepository -DskipTests --settings /var/maven/.m2/settings.xml deploy
  ./edifice publish --clients=true --dry-run=false --service=false  --project-type=entcore $EDIFICE_CLI_DEBUG_OPTION
}

# Publishes on Nexus too (ENABLING-1461) the npm clients that publish put on npmjs (broker-parent/broker-client/{nest,node}),
# with the same content, version and tag : nothing is generated nor built again, each package is packed again. Only a version
# that is on npmjs goes to Nexus (publish may have failed before it), and a version already on Nexus is left as it is.
# The generated .npmrc routes the scope @edifice.io to npmjs, and the registry of a scope wins over --registry : the archive is
# published from a directory of its own, outside the workspace, with a configuration that only holds the credentials of Nexus.
# Temporary : at the cut-over of npmjs (ENABLING-1458), edifice-cli publishes on Nexus and this goes away.
#   NEXUS_NPM_AUTH   base64 of <user>:<password> of the npm repository of Nexus
publishNexusNpm() {
  if [ -z "$NEXUS_NPM_AUTH" ]; then
    echo "NEXUS_NPM_AUTH is required to publish on Nexus"
    return 1
  fi
  # The tag of edifice publish : the branch that git reports, main => latest
  local branch tag dir failed=0
  branch=$(git rev-parse --abbrev-ref HEAD | sed -e "s|origin/||g")
  tag=$([ "$branch" = "main" ] && echo "latest" || echo "$branch")
  for dir in broker-parent/broker-client/nest broker-parent/broker-client/node; do
    if [ ! -f "$dir/package.json" ]; then
      echo "[publishNexusNpm] $dir was not generated"
      failed=1
      continue
    fi
    echo "[publishNexusNpm] $dir"
    docker compose run -T --rm -e NEXUS_NPM_AUTH -e TAG="$tag" -w "/usr/src/maven/$dir" maven sh -s <<'EOF' || failed=1
set -e
registry=https://maven.opendigitaleducation.com/repository/npm-edifice/
name=$(node -p "require('./package.json').name")
version=$(node -p "require('./package.json').version")
work=$(mktemp -d)
trap 'rm -Rf "$work"' EXIT
: >"$work/.npmrc"
# npm with a configuration of its own, run from the directory of the archive (no .npmrc of the workspace)
npmIn() {
  (cd "$work" && npm --userconfig "$work/.npmrc" --cache "$work/cache" "$@")
}
# npmjs may take a little time to show a version that was just published
found=""
for try in 1 2 3; do
  found=$(npmIn view "$name@$version" version --registry https://registry.npmjs.org/ 2>/dev/null || true)
  if [ -n "$found" ]; then break; fi
  if [ "$try" != 3 ]; then sleep 20; fi
done
if [ -z "$found" ]; then
  echo "$name@$version is not on npmjs : nothing to publish on Nexus"
  exit 1
fi
# Read anonymously : wrong credentials must not hide a version that is there
if [ -n "$(npmIn view "$name@$version" version --registry "$registry" 2>/dev/null || true)" ]; then
  echo "$name@$version is already published on Nexus"
  exit 0
fi
archive=$(npm pack --ignore-scripts --pack-destination "$work" | tail -1)
printf '%s:_auth=%s\n' "${registry#https:}" "$NEXUS_NPM_AUTH" >"$work/.npmrc"
npmIn publish "$work/$archive" --registry "$registry" --access public --tag "$TAG" --ignore-scripts
echo "$name@$version published on Nexus (tag $TAG)"
EOF
  done
  return $failed
}

if [ ! -e .env ]; then
  init
fi

for param in "$@"
do
  case $param in
    '--no-user')
      ;;
    init)
      init
      ;;
    clean)
      clean
      ;;
    install)
      install
      ;;
    test)
      test
      ;;
    publish)
      publish
      ;;
    publishNexusNpm)
      publishNexusNpm
      ;;
    *)
      echo "Invalid argument : $param"
  esac
  if [ ! $? -eq 0 ]; then
    exit 1
  fi
done