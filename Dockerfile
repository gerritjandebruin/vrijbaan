# Vrijbaan-server met de gebouwde webapp, als één image.
# Draait als Home Assistant-add-on (gerritjandebruin/hassio-addons) of los met Docker:
#
#   docker run -p 8000:8000 -v vrijbaan-data:/data ghcr.io/gerritjandebruin/amd64-vrijbaan:<versie>

# --- webapp: platformonafhankelijke statische bestanden, dus op het bouwplatform zelf (geen emulatie) ---
FROM --platform=$BUILDPLATFORM node:22-alpine AS web
WORKDIR /web
COPY web/package.json web/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY web/ ./
RUN npm run build

# --- server ---
FROM python:3.13-slim

RUN pip install --no-cache-dir uv==0.13.4

ENV UV_COMPILE_BYTECODE=1 \
    UV_LINK_MODE=copy \
    UV_PROJECT_ENVIRONMENT=/app/.venv \
    PATH=/app/.venv/bin:$PATH \
    PYTHONUNBUFFERED=1

WORKDIR /app/server
# Eerst alleen de afhankelijkheden, zodat die laag bij een codewijziging uit de cache komt.
COPY server/pyproject.toml server/uv.lock server/README.md ./
RUN uv sync --frozen --no-dev --no-install-project
COPY server/src ./src
RUN uv sync --frozen --no-dev

COPY app/src/main/assets/vild_places.csv /app/vild_places.csv
COPY --from=web /web/dist /app/web

# /data blijft bewaard (bij een add-on regelt Home Assistant dat): daar komt de configuratietabel.
ENV VRIJBAAN_DATA_DIR=/data \
    VRIJBAAN_PLACES_FILE=/app/vild_places.csv \
    VRIJBAAN_WEB_DIR=/app/web

ARG BUILD_ARCH=amd64
ARG BUILD_VERSION=dev
# /api/health meldt deze versie; het uitrolscript wacht daarop.
ENV VRIJBAAN_VERSION=${BUILD_VERSION}
LABEL io.hass.type="addon" \
      io.hass.arch="${BUILD_ARCH}" \
      io.hass.version="${BUILD_VERSION}" \
      org.opencontainers.image.title="Vrijbaan" \
      org.opencontainers.image.source="https://github.com/gerritjandebruin/vrijbaan"

EXPOSE 8000
CMD ["uvicorn", "vrijbaan.api:app", "--host", "0.0.0.0", "--port", "8000"]
