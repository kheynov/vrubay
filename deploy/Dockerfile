FROM eclipse-temurin:21-jre-jammy
WORKDIR /opt/vrubay
ENV VRUBAY_DB=/data/vrubay.sqlite VRUBAY_BIND=0.0.0.0 VRUBAY_PORT=8080
USER 1000:1000
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/opt/vrubay/vrubay.jar"]
