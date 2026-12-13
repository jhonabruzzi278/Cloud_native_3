FROM node:24-alpine AS build
WORKDIR /src
COPY package.json package-lock.json ./
RUN npm ci
COPY . .
# true solo en el entorno local, para probar sin Entra ID. La imagen que va a AWS se construye con false.
ARG VITE_DEV_AUTH=false
ENV VITE_DEV_AUTH=$VITE_DEV_AUTH
# La imagen solo se construye si pasan las pruebas y el bundle no conoce hosts internos.
RUN npm test && npm run build && npm run verificar-bundle

FROM nginx:1.30-alpine
COPY --from=build /src/dist /usr/share/nginx/html
COPY nginx/default.conf.template /etc/nginx/templates/default.conf.template
COPY nginx/15-config.envsh /docker-entrypoint.d/15-config.envsh
RUN sed -i 's/\r$//' /docker-entrypoint.d/15-config.envsh /etc/nginx/templates/default.conf.template \
    && chmod +x /docker-entrypoint.d/15-config.envsh
EXPOSE 8080
HEALTHCHECK --interval=10s --timeout=3s --retries=6 CMD wget -qO /dev/null http://127.0.0.1:8080/health || exit 1
