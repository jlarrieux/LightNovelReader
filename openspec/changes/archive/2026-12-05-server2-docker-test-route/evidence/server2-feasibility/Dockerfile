FROM docker.io/library/eclipse-temurin:17-jdk-jammy@sha256:67c4f7e95133c2013ad8cd5de9c833afa970c70fa158fac500c8130054d75553 AS java

FROM docker.io/library/python:3.12-slim-bookworm@sha256:1475c4f5b6bcb7d35e57661d6f5d7429ec4041275633c15f2b49350ac898276d

COPY --from=java /opt/java/openjdk /opt/java/openjdk

ENV JAVA_HOME=/opt/java/openjdk \
    JAVA_TOOL_OPTIONS=-Dorg.gradle.native=false \
    ANDROID_HOME=/opt/android-sdk \
    ANDROID_SDK_ROOT=/opt/android-sdk \
    GRADLE_USER_HOME=/opt/gradle-home \
    HOME=/tmp \
    TMPDIR=/tmp \
    PATH=/opt/java/openjdk/bin:/usr/local/bin:/usr/bin:/bin

WORKDIR /opt/project
COPY . /opt/project

RUN python3 /opt/project/openspec/changes/server2-docker-test-route/evidence/server2-feasibility/bootstrap.py
