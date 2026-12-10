FROM maven:3.9-eclipse-temurin-25 AS build
WORKDIR /app

# Copia as dependências primeiro para aproveitar o cache do Docker
COPY pom.xml .
RUN mvn dependency:go-offline -B

# Copia o código fonte e gera o .jar; separa os jars do Playwright para instalar o Chromium na etapa seguinte
COPY src ./src
# Versão do artefato (a da tag, no pipeline); sem ela vale a do pom.
ARG VERSAO=
RUN mvn clean package -DskipTests ${VERSAO:+-Drevision=$VERSAO} \
    && mvn dependency:copy-dependencies -B -DincludeGroupIds=com.microsoft.playwright,com.google.code.gson \
       -DoutputDirectory=/playwright-cli

# ---- Etapa 2: Execução ----
# Ubuntu (noble), não Alpine: o Chromium do Playwright não roda em musl (SPK-01).
FROM eclipse-temurin:25-jre-noble
WORKDIR /app

# ffmpeg grava as partes do vídeo; libatomic1 é exigida pelo Node que o Playwright embute.
RUN apt-get update \
    && apt-get install -y --no-install-recommends ffmpeg libatomic1 \
    && rm -rf /var/lib/apt/lists/*

# Chromium e as dependências dele instalados na imagem, na mesma versão do Playwright que o código usa; na execução
# nada é baixado.
ENV PLAYWRIGHT_BROWSERS_PATH=/ms-playwright
COPY --from=build /playwright-cli /tmp/playwright-cli
RUN java -cp "/tmp/playwright-cli/*" com.microsoft.playwright.CLI install --with-deps chromium \
    && rm -rf /tmp/playwright-cli /var/lib/apt/lists/*
ENV PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD=1
# A primeira abertura do Playwright extrai o driver (Node); na subida, não na primeira captura (SPK-01).
ENV CAPTURE_WARM_UP=true

COPY --from=build /app/target/*.jar app.jar

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "app.jar"]
