# Stage 1: Build Spring Boot fat JAR with Maven
FROM maven:3.9-eclipse-temurin-21 AS builder

WORKDIR /build

RUN cat <<'EOF' > /build/settings.xml
<settings>
  <mirrors>
    <mirror>
      <id>aliyunmaven</id>
      <mirrorOf>central</mirrorOf>
      <name>Aliyun Maven Mirror</name>
      <url>https://maven.aliyun.com/repository/public</url>
    </mirror>
  </mirrors>
</settings>
EOF

COPY pom.xml .
RUN --mount=type=cache,target=/root/.m2/repository \
    mvn -B -s /build/settings.xml dependency:go-offline

COPY src ./src
RUN --mount=type=cache,target=/root/.m2/repository \
    mvn -B -s /build/settings.xml package -DskipTests

# Stage 2: Minimal JRE runtime image
FROM eclipse-temurin:21-jre

WORKDIR /app

ENV TZ=Asia/Shanghai \
    LANG=C.UTF-8 \
    JAVA_OPTS="-XX:MaxRAMPercentage=75.0 -Dfile.encoding=UTF-8 -Duser.timezone=Asia/Shanghai"

COPY --from=builder /build/target/donglin-tabletennis-*.jar /app/app.jar

EXPOSE 8082

HEALTHCHECK --interval=15s --timeout=5s --start-period=45s --retries=5 \
  CMD bash -c 'exec 3<>/dev/tcp/127.0.0.1/8082' || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
