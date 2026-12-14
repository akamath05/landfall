# Spark needs a JVM; Ubuntu 24.04 ships Python 3.12.
FROM eclipse-temurin:21-jre-noble
RUN apt-get update \
    && apt-get install -y --no-install-recommends python3 python3-venv \
    && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY pyproject.toml ./
COPY landfall_pipeline ./landfall_pipeline
RUN python3 -m venv /venv && /venv/bin/pip install --no-cache-dir .
ENV PATH=/venv/bin:$PATH \
    LANDFALL_DATA=/data \
    LANDFALL_ONTOLOGY=/ontology/ontology.yaml
# fetch skips files already in /data/raw.
CMD ["sh", "-c", "landfall-fetch && landfall-build"]
