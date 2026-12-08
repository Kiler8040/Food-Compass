# Food Compass demo site: everything is copied into the image, so the container needs no access
# to the project folder (Documents/iCloud) and the same image also runs on another server.
FROM nginx:1.27-alpine
COPY nginx/default.conf /etc/nginx/conf.d/default.conf
COPY site/ /usr/share/nginx/html/
