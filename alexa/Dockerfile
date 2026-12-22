FROM python:3.13-alpine
RUN pip install --no-cache-dir "cryptography>=43" && apk add --no-cache ca-certificates
COPY skill.py /app/skill.py
USER 65532
CMD ["python", "-u", "/app/skill.py"]
