FROM python:3.13-alpine
RUN pip install --no-cache-dir "cryptography>=43" && apk add --no-cache ca-certificates \
    && mkdir /data && chown 65532:65532 /data
COPY skill.py /app/skill.py
USER 65532
VOLUME /data
CMD ["python", "-u", "/app/skill.py"]
