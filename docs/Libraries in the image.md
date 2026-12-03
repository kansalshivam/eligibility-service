# Libraries in the image (egovio/eligibility-service:0.2.0)

Written by `tools/library_list.py` on 2026-12-03. Part of the release checklist:
what is inside the image, so a reviewer can check it against known issues. Image scan of the same image:
`deploy/test/trivy-report.txt`.

Runtime: openjdk version "25.0.5.1" 2026-11-17 LTS

## Java libraries (55)

| Group | Library | Version |
|---|---|---|
| ch.qos.logback | logback-classic | 1.5.38 |
| ch.qos.logback | logback-core | 1.5.38 |
| com.fasterxml | classmate | 1.7.3 |
| com.fasterxml.jackson.core | jackson-annotations | 2.21 |
| commons-logging | commons-logging | 1.3.6 |
| io.micrometer | micrometer-commons | 1.17.1 |
| io.micrometer | micrometer-core | 1.17.1 |
| io.micrometer | micrometer-jakarta9 | 1.17.1 |
| io.micrometer | micrometer-observation | 1.17.1 |
| jakarta.annotation | jakarta.annotation-api | 3.0.0 |
| jakarta.validation | jakarta.validation-api | 3.1.1 |
| org.apache.logging.log4j | log4j-api | 2.25.5 |
| org.apache.logging.log4j | log4j-to-slf4j | 2.25.5 |
| org.apache.tomcat.embed | tomcat-embed-core | 11.0.25 |
| org.apache.tomcat.embed | tomcat-embed-el | 11.0.25 |
| org.apache.tomcat.embed | tomcat-embed-websocket | 11.0.25 |
| org.hdrhistogram | HdrHistogram | 2.2.2 |
| org.hibernate.validator | hibernate-validator | 9.1.3.Final |
| org.jboss.logging | jboss-logging | 3.6.3.Final |
| org.jspecify | jspecify | 1.0.1 |
| org.slf4j | jul-to-slf4j | 2.0.18 |
| org.slf4j | slf4j-api | 2.0.18 |
| org.springframework | spring-aop | 7.0.9 |
| org.springframework | spring-beans | 7.0.9 |
| org.springframework | spring-context | 7.0.9 |
| org.springframework | spring-core | 7.0.9 |
| org.springframework | spring-expression | 7.0.9 |
| org.springframework | spring-web | 7.0.9 |
| org.springframework | spring-webmvc | 7.0.9 |
| org.springframework.boot | spring-boot | 4.1.1 |
| org.springframework.boot | spring-boot-actuator | 4.1.1 |
| org.springframework.boot | spring-boot-actuator-autoconfigure | 4.1.1 |
| org.springframework.boot | spring-boot-autoconfigure | 4.1.1 |
| org.springframework.boot | spring-boot-health | 4.1.1 |
| org.springframework.boot | spring-boot-http-converter | 4.1.1 |
| org.springframework.boot | spring-boot-jackson | 4.1.1 |
| org.springframework.boot | spring-boot-micrometer-metrics | 4.1.1 |
| org.springframework.boot | spring-boot-micrometer-observation | 4.1.1 |
| org.springframework.boot | spring-boot-servlet | 4.1.1 |
| org.springframework.boot | spring-boot-starter | 4.1.1 |
| org.springframework.boot | spring-boot-starter-actuator | 4.1.1 |
| org.springframework.boot | spring-boot-starter-jackson | 4.1.1 |
| org.springframework.boot | spring-boot-starter-logging | 4.1.1 |
| org.springframework.boot | spring-boot-starter-micrometer-metrics | 4.1.1 |
| org.springframework.boot | spring-boot-starter-tomcat | 4.1.1 |
| org.springframework.boot | spring-boot-starter-tomcat-runtime | 4.1.1 |
| org.springframework.boot | spring-boot-starter-validation | 4.1.1 |
| org.springframework.boot | spring-boot-starter-web | 4.1.1 |
| org.springframework.boot | spring-boot-tomcat | 4.1.1 |
| org.springframework.boot | spring-boot-validation | 4.1.1 |
| org.springframework.boot | spring-boot-web-server | 4.1.1 |
| org.springframework.boot | spring-boot-webmvc | 4.1.1 |
| org.yaml | snakeyaml | 2.6 |
| tools.jackson.core | jackson-core | 3.1.7 |
| tools.jackson.core | jackson-databind | 3.1.7 |

## System packages in the image (44)

Base image `eclipse-temurin:25-jre-alpine`, upgraded at build (`apk upgrade`).

- acl-libs-2.3.2-r1
- alpine-baselayout-3.7.2-r1
- alpine-baselayout-data-3.7.2-r1
- alpine-keys-2.6-r0
- alpine-release-3.24.4-r0
- apk-tools-3.0.11-r0
- brotli-libs-1.2.1-r0
- busybox-1.37.0-r32
- busybox-binsh-1.37.0-r32
- ca-certificates-20261020-r0
- ca-certificates-bundle-20261020-r0
- coreutils-9.11-r0
- coreutils-env-9.11-r0
- coreutils-fmt-9.11-r0
- coreutils-sha512sum-9.11-r0
- encodings-1.1.0-r0
- font-dejavu-2.37-r6
- fontconfig-2.17.1-r1
- freetype-2.14.3-r0
- libapk-3.0.11-r0
- libattr-2.5.2-r2
- libbz2-1.0.8-r6
- libcrypto3-3.5.10-r0
- libexpat-2.11.0-r0
- libffi-3.8.2-r0
- libfontenc-1.1.10-r0
- libintl-1.0-r0
- libpng-1.6.59-r0
- libssl3-3.5.10-r0
- libtasn1-4.21.0-r0
- mkfontscale-1.2.4-r0
- musl-1.2.6-r3
- musl-locales-0.1.0-r1
- musl-locales-lang-0.1.0-r1
- musl-utils-1.2.6-r3
- openssl-3.5.10-r0
- p11-kit-0.26.2-r0
- p11-kit-trust-0.26.2-r0
- scanelf-1.3.9-r1
- skalibs-libs-2.15.0.0-r0
- ssl_client-1.37.0-r32
- tzdata-2026f-r0
- utmps-libs-0.1.3.3-r0
- zlib-1.4-r0
