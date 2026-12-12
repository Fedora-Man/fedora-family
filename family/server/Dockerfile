# Fedora Family home hub. Built from the folder that dist.sh makes: familyhub/ is the program, built on the computer.
FROM eclipse-temurin:21-jre
LABEL org.opencontainers.image.title="Fedora Family home hub" \
      org.opencontainers.image.description="Keeps a copy of the family so kids' devices stay in reach while the parents are out" \
      org.opencontainers.image.source="https://github.com/Fedora-Man/fedora-family" \
      org.opencontainers.image.licenses="GPL-3.0"
COPY familyhub /app
# The apps this hub hands out to the family's devices (FedoraFamily-<version>-{kids,parents}-release.apk), so they
# update from the hub and never need GitHub. The folder may be empty: the hub then looks for releases on GitHub.
COPY apps /app/apps
ENV HUB_APPS=/app/apps
# Caddy, for a hub with PUBLIC_DOMAIN set: the proxy that brings the family's devices in from the internet.
COPY --from=caddy:2 /usr/bin/caddy /usr/bin/caddy
# Everything it keeps (the family, its pairing, app files on their way to kids' devices) lives under /data.
ENV DATA_DIR=/data
VOLUME /data
# 47615: the family's devices connect here. 47616: a small status page with the code to pair with.
# 47617: the family's devices from the internet, through a proxy. 443: the built-in proxy, with PUBLIC_DOMAIN set.
EXPOSE 47615 47616 47617 443
CMD ["/app/bin/familyhub"]
