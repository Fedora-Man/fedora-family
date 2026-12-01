# Fedora Family home hub. Built from the folder that dist.sh makes: familyhub/ is the program, built on the computer.
FROM eclipse-temurin:21-jre
COPY familyhub /app
# Everything it keeps (the family, its pairing, app files on their way to kids' devices) lives under /data.
ENV DATA_DIR=/data
VOLUME /data
# 47615: the family's devices connect here. 47616: a small status page with the code to pair with.
EXPOSE 47615 47616
CMD ["/app/bin/familyhub"]
