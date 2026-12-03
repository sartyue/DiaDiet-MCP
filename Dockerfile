# 一个镜像：Spring Boot 后端 + 前端静态文件，对外只需要 8080
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /src
COPY backend/pom.xml backend/settings.xml ./
RUN mvn -s settings.xml -B -DskipTests dependency:go-offline
COPY backend/src ./src
RUN mvn -s settings.xml -B -DskipTests package

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /src/target/diadiet-backend-1.0.0.jar ./app.jar
# static-locations 里的 file:./deploy_full/ 就是这里
COPY deploy_full ./deploy_full
# 默认关掉"动态口令直接显示"；课程演示需要时用 -e ADMIN_DEMO_CODE=1
ENV ADMIN_DEMO_CODE=0
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]