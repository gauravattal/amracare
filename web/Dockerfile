# DEV-016: the staff web app image. The login server address is built into the JavaScript (Vite), so pass it:
#   docker build --build-arg OIDC_AUTHORITY=https://login.amracare.in/realms/amracare -t amracare-web web
FROM node:22-bookworm-slim AS build
WORKDIR /web
RUN npm install -g pnpm@10.34.10 --silent
COPY package.json pnpm-lock.yaml ./
RUN pnpm install --frozen-lockfile
COPY . .
ARG OIDC_AUTHORITY=https://login.amracare.in/realms/amracare
ARG OIDC_CLIENT_ID=amracare-web
ENV VITE_OIDC_AUTHORITY=${OIDC_AUTHORITY} VITE_OIDC_CLIENT_ID=${OIDC_CLIENT_ID}
RUN pnpm exec tsc -b && pnpm exec vite build --mode production

FROM nginxinc/nginx-unprivileged:1.31.7-alpine
LABEL org.opencontainers.image.source="https://github.com/gauravattal/amracare" \
      org.opencontainers.image.description="AmraCare staff web app"
COPY --from=build /web/dist /usr/share/nginx/html
COPY nginx.conf.template /etc/nginx/templates/default.conf.template
ENV LOGIN_ORIGIN=https://login.amracare.in \
    NGINX_ENVSUBST_FILTER=^LOGIN_ORIGIN$
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=3s CMD wget -qO- http://127.0.0.1:8080/healthz || exit 1
