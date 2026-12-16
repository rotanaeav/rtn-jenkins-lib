ARG NGINX_IMAGE=nginx:alpine-slim

FROM ${NGINX_IMAGE}
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY . /usr/share/nginx/html
RUN rm -f /usr/share/nginx/html/Dockerfile \
          /usr/share/nginx/html/nginx.conf \
          /usr/share/nginx/html/Jenkinsfile
EXPOSE 80
ENTRYPOINT ["nginx", "-g", "daemon off;"]
