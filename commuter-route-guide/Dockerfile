# Build + run RoutePH on any host that supports Docker (Railway, Render, Fly.io ...)
FROM eclipse-temurin:21-jdk AS build
WORKDIR /app
COPY src ./src
RUN mkdir out && javac -encoding UTF-8 -d out src/com/mycompany/routeph1/*.java
ADD https://repo1.maven.org/maven2/com/mysql/mysql-connector-j/8.4.0/mysql-connector-j-8.4.0.jar /app/lib/mysql-connector-j.jar

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /app/out ./out
COPY --from=build /app/lib ./lib
COPY web ./web
ENV WEB_DIR=web
EXPOSE 8080
CMD ["java", "-cp", "out:lib/*", "com.mycompany.routeph1.WebServer"]
