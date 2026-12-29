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
  npmjsBefore
  ./edifice publish --clients=true --dry-run=false --service=false  --project-type=entcore $EDIFICE_CLI_DEBUG_OPTION
}

# The npm clients that edifice publish puts on npmjs, also published on Nexus by publishNexusNpm (ENABLING-1461)
NPM_CLIENTS="broker-parent/broker-client/nest broker-parent/broker-client/node"
# Where publish notes the clients whose version was on npmjs before it (node_modules is never packed)
NPMJS_BEFORE=node_modules/.npmjs-before
# Image of the pnpm of edifice publish (edifice-cli : --pnpm-image), for an archive identical to the one it publishes. To change
# with the default of edifice-cli : another pnpm may pack other bytes
PNPM_IMAGE=opendigitaleducation/mvn-java25-node22:latest
# Runs a command in the directory $1 of the workspace, in the container of the pnpm of edifice publish : same image, user and
# volumes (edifice-cli : getDockerCommandForPnpm), the input given to it. Extra options of docker run before the image : PNPM_RUN_OPTS
pnpmRun() {
  local dir=$1
  shift
  docker run -i --rm -u "$(id -u):$(id -g)" -w /home/node/app -v "$PWD/$dir:/home/node/app" -v "$HOME/.pnpm:/.pnpm" \
    -v "$HOME/.npm:/.npm" $PNPM_RUN_OPTS "$PNPM_IMAGE" "$@"
}

# Notes the npm clients whose version is already on npmjs : edifice publish does not publish them again, then publishNexusNpm must
# not publish them on Nexus either (it would pack them again, maybe not the bytes npmjs has). Run before edifice publish : only
# versions published long ago are looked for, they are on npmjs for sure. Only a 404 of npmjs means absent : any other error
# (network, docker) counts as present, the version is then left to the republication of Nexus.
npmjsBefore() {
  local dir found
  rm -Rf "$NPMJS_BEFORE"
  mkdir -p "$NPMJS_BEFORE"
  for dir in $NPM_CLIENTS; do
    [ -f "$dir/package.json" ] || continue
    found=$(pnpmRun "$dir" sh -s <<'EOF'
name=$(node -p "require('./package.json').name")
version=$(node -p "require('./package.json').version")
cd /tmp
if out=$(npm view "$name@$version" version --registry https://registry.npmjs.org/ 2>/tmp/npm-view.err); then
  [ -n "$out" ] && echo present || echo absent
elif grep -q E404 /tmp/npm-view.err; then
  echo absent
else
  echo error
fi
EOF
)
    if [ "$found" != absent ]; then
      [ "$found" = present ] || echo "[publish] $dir : npmjs could not be read, its version is left to the republication of Nexus"
      touch "$NPMJS_BEFORE/$(basename "$dir")"
    fi
  done
}

# Publishes on Nexus too (ENABLING-1461) the npm clients that publish has just put on npmjs, with the same version and tag : nothing
# is generated nor built again. Each client is packed again, by the same pnpm in the same image as edifice publish, so that the
# archive is the one of npmjs. Run only when publish succeeded : a client whose version was on npmjs before (npmjsBefore) is left
# to the republication of Nexus, and a version already on Nexus is left as it is.
# The generated .npmrc routes the scope @edifice.io to npmjs, and the registry of a scope wins over --registry : the archive is
# published from a directory of its own, outside the workspace, with a configuration that only holds the credentials of Nexus.
# Temporary : at the cut-over of npmjs (ENABLING-1458), edifice-cli publishes on Nexus and this goes away.
#   NEXUS_NPM_AUTH   base64 of <user>:<password> of the npm repository of Nexus
publishNexusNpm() {
  # No trace (DEBUG=true) : it would show the credentials
  { set +x; } 2>/dev/null
  if [ -z "${NEXUS_NPM_AUTH:+set}" ]; then
    echo "NEXUS_NPM_AUTH is required to publish on Nexus"
    return 1
  fi
  # The tag of edifice publish : GIT_BRANCH first (Jenkins checks out a detached HEAD), then the branch of git,
  # main or master => latest, a name npm reads as a semver range (6.17.x, v6, ~6.17...) => branch-<name>
  # (edifice-cli : utils.GetNpmTagFromBranch)
  local branch tag dir failed=0
  branch=$(echo "${GIT_BRANCH:-$(git rev-parse --abbrev-ref HEAD)}" | sed -e "s|origin/||g")
  case "$branch" in
    main|master) tag=latest ;;
    x|X|'*'|[vV][xX*]|[0-9]*|[vV][0-9]*|[xX*].*|[vV][xX*].*|[\<\>=~^]*) tag=branch-$branch ;;
    *) tag=$branch ;;
  esac
  if [ -z "$tag" ] || [ "$tag" = "HEAD" ]; then
    echo "[publishNexusNpm] no branch name to tag the clients (GIT_BRANCH is empty and HEAD is detached)"
    return 1
  fi
  for dir in $NPM_CLIENTS; do
    if [ ! -f "$dir/package.json" ]; then
      echo "[publishNexusNpm] $dir was not generated"
      failed=1
      continue
    fi
    if [ -e "$NPMJS_BEFORE/$(basename "$dir")" ]; then
      echo "[publishNexusNpm] $dir : its version was on npmjs before this build, left to the republication of Nexus"
      continue
    fi
    echo "[publishNexusNpm] $dir"
    PNPM_RUN_OPTS="-e NEXUS_NPM_AUTH -e TAG=$tag" pnpmRun "$dir" sh -s <<'EOF' || failed=1
set -e
registry=https://maven.opendigitaleducation.com/repository/npm-edifice/
name=$(node -p "require('./package.json').name")
version=$(node -p "require('./package.json').version")
work=$(mktemp -d)
trap 'rm -Rf "$work"' EXIT
: >"$work/.npmrc"
# npm with a configuration of its own, run from the directory of the archive (no .npmrc of the workspace)
npmIn() {
  (cd "$work" && npm --userconfig "$work/.npmrc" --cache "$work/cache" --registry "$registry" "$@")
}
# Read anonymously : wrong credentials must not hide a version that is there
if [ -n "$(npmIn view "$name@$version" version 2>/dev/null || true)" ]; then
  echo "$name@$version is already published on Nexus"
  exit 0
fi
pnpm pack --pack-destination "$work/archive" >/dev/null
archive=$(ls "$work"/archive/*.tgz)
printf '%s:_auth=%s\n' "${registry#https:}" "$NEXUS_NPM_AUTH" >"$work/.npmrc"
npmIn publish "$archive" --access public --tag "$TAG" --ignore-scripts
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