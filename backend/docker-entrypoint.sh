#!/usr/bin/env sh
set -eu

mkdir -p "${DOCUMENT_STORAGE_PATH:-/var/businessflow/documents}"
chown -R 10001:10001 "${DOCUMENT_STORAGE_PATH:-/var/businessflow/documents}"

exec su -s /bin/sh app -c 'exec /opt/java/openjdk/bin/java -XX:MaxRAMPercentage=75 -Djava.security.egd=file:/dev/urandom -jar /app/app.jar'
