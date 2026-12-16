ARG NODE_IMAGE=node:alpine
ARG NGINX_IMAGE=nginx:alpine-slim

FROM ${NODE_IMAGE} AS builder
WORKDIR /app
COPY package*.json ./
RUN npm install
COPY . .
RUN npm run build && \
    if [ -d dist ]; then cp -r dist /app/out; \
    elif [ -d build ]; then cp -r build /app/out; \
    else echo "Build output folder (dist or build) not found!" && exit 1; fi

FROM ${NGINX_IMAGE}
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=builder /app/out /usr/share/nginx/html
EXPOSE 80
ENTRYPOINT ["nginx", "-g", "daemon off;"]
