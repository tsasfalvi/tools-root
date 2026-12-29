FROM ubuntu:26.04

# UID/GID must match the host user's so files in the bind-mounted workspace have the same
# owner on both sides. The values come from .env (see .env.example).
ARG UID=1000
ARG GID=1000
ARG USERNAME=dev
ARG WORKSPACE=/workspace

# Ubuntu already ships user/group "ubuntu" at 1000: rename it rather than creating a second user.
# Ownership is verified so a base-image change fails the build instead of silently mismatching.
RUN groupmod -n "${USERNAME}" ubuntu \
    && usermod -l "${USERNAME}" -d "/home/${USERNAME}" -m ubuntu \
    && [ "$(id -u "${USERNAME}")" = "${UID}" ] && [ "$(id -g "${USERNAME}")" = "${GID}" ]

# Ubuntu 26.04 LTS ships with JDK 21
# No sudo: the distro is managed here; anything persistent lives on a volume.
RUN apt-get update \
    && apt-get upgrade -y \
    && apt-get install -y --no-install-recommends \
       ca-certificates git openssh-client jq yq ripgrep python3 python3-pip curl unzip zip less procps vim \
       nodejs npm maven openjdk-21-jdk-headless \
    && apt-get clean \
    && rm -rf /var/lib/apt/lists/*
ENV JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64

USER ${USERNAME}
ENV HOME=/home/${USERNAME} \
    CLAUDE_CONFIG_DIR=/home/${USERNAME}/.claude-docker \
    NPM_CONFIG_PREFIX=/home/${USERNAME}/.npm-global \
    PATH=/home/${USERNAME}/.npm-global/bin:$PATH

# Mount points must exist and be owned by the user, otherwise Docker creates the
# named volumes root-owned and Claude can't save credentials / caches.
RUN mkdir -p ${CLAUDE_CONFIG_DIR} ${HOME}/.m2 ${HOME}/.gradle

RUN npm install -g @anthropic-ai/claude-code

WORKDIR ${WORKSPACE}
CMD ["sleep", "infinity"]
