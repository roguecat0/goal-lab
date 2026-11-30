FROM python:3.13-alpine
WORKDIR /app
COPY app.py .
RUN adduser -D -u 10001 app && mkdir /data && chown app /data
USER app
VOLUME /data
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=3s CMD wget -qO- http://127.0.0.1:8080/healthz || exit 1
CMD ["python", "-u", "app.py"]
