FROM python:3.13-slim

# XRAY_VERSION: тег релиза Xray (проверен в CI вместе с ядром приложения) или "latest"
ARG XRAY_VERSION=v26.10.29
RUN set -eux; \
    apt-get update; apt-get install -y --no-install-recommends curl unzip ca-certificates; \
    case "$(dpkg --print-architecture)" in amd64) A=64;; arm64) A=arm64-v8a;; *) echo "unsupported arch"; exit 1;; esac; \
    if [ "$XRAY_VERSION" = latest ]; then P=latest/download; else P="download/$XRAY_VERSION"; fi; \
    curl -fsSL -o /tmp/xray.zip "https://github.com/XTLS/Xray-core/releases/$P/Xray-linux-$A.zip"; \
    unzip /tmp/xray.zip xray geoip.dat geosite.dat -d /usr/local/bin; rm /tmp/xray.zip; \
    apt-get purge -y curl unzip; apt-get autoremove -y; rm -rf /var/lib/apt/lists/*; \
    xray version

WORKDIR /srv
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
COPY app app

ENV DATA_DIR=/data PYTHONUNBUFFERED=1
VOLUME /data
HEALTHCHECK --interval=60s --timeout=5s CMD python -c "import urllib.request;urllib.request.urlopen('http://127.0.0.1:8000/healthz')"
CMD ["uvicorn", "app.main:run", "--factory", "--host", "127.0.0.1", "--port", "8000", \
     "--proxy-headers", "--forwarded-allow-ips", "127.0.0.1", "--no-server-header", \
     "--no-access-log"]
