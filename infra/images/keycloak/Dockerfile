# DEV-016: Keycloak for production, with the AmraCare mobile-OTP extension built in and an optimised start.
# Build context: the repository root (needs backend/keycloak-otp/build/libs/amracare-keycloak-otp.jar):
#   docker build -f infra/images/keycloak/Dockerfile -t amracare-keycloak .
# Same version as backend/keycloak-otp (keycloakVersion) and infra/compose.yaml.
FROM quay.io/keycloak/keycloak:26.4.7 AS builder
ENV KC_DB=postgres \
    KC_HEALTH_ENABLED=true \
    KC_METRICS_ENABLED=true \
    KC_FEATURES_DISABLED=impersonation
COPY backend/keycloak-otp/build/libs/amracare-keycloak-otp.jar /opt/keycloak/providers/
RUN /opt/keycloak/bin/kc.sh build

FROM quay.io/keycloak/keycloak:26.4.7
LABEL org.opencontainers.image.source="https://github.com/gauravattal/amracare" \
      org.opencontainers.image.description="AmraCare Keycloak with the mobile OTP extension"
COPY --from=builder /opt/keycloak/ /opt/keycloak/
ENV TZ=Asia/Kolkata
ENTRYPOINT ["/opt/keycloak/bin/kc.sh"]
CMD ["start", "--optimized", "--import-realm"]
