# syntax=docker/dockerfile:1
# Multi-stage build for coupling-history-checker (chc).
# Pins JDK 21 and Maven 3.9.9; runtime carries the same JRE major.

# Tags are pinned to a full version; add @sha256:<digest> after `docker pull` to freeze the bytes too.
FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
COPY src ./src
RUN mvn package -DskipTests

FROM eclipse-temurin:21.0.5_11-jre
WORKDIR /opt/chc

# Non-root runtime user (fixed UID so orchestrators can check it).
RUN groupadd --system --gid 10001 chc && useradd --system --uid 10001 --gid chc --no-create-home chc

# Keep pom.xml and an empty src/main so the bin/chc freshness check does not
# print find errors in the runtime image. The jar is copied last so its mtime
# is the newest of the three.
COPY --from=build /build/pom.xml ./pom.xml
RUN mkdir -p src/main
COPY --from=build /build/target/chc.jar ./target/chc.jar
COPY bin/chc ./bin/chc
RUN chmod +x ./bin/chc
# The mining scripts for idc-release and vhat-check. The image has no Python interpreter, so those
# two commands need a derived image with python3 and the packages in python/requirements-mining.txt.
COPY python ./python
# Reset jar mtime so the wrapper's freshness check does not fire against
# the empty src/main directory created above.
RUN touch target/chc.jar

# Heap flags matching the local wrapper's defaults (fine for quickstart-sized repos).
# Override for larger repos, e.g. smaller:
#   docker run -e JAVA_OPTS="-Xmx4g" ...
# or Netty-scale (needs 12g; OOMs at 5g):
#   docker run -e JAVA_OPTS="-Xmx12g -Xss32m" ...
ENV JAVA_OPTS="-Xmx8g -Xss32m -XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=/tmp/chc-heapdump.hprof"
ENV PATH="/opt/chc/bin:${PATH}"
# The non-root user has no home directory; JGit and the Python tools need a writable HOME.
ENV HOME=/tmp

USER 10001:10001

ENTRYPOINT ["chc"]
