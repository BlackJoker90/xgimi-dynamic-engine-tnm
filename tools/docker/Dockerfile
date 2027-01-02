FROM debian:bookworm-slim AS builder

ENV DEBIAN_FRONTEND=noninteractive
RUN apt-get update && apt-get install -y --no-install-recommends \
        gcc \
        libc6-dev \
        libavformat-dev \
        libavcodec-dev \
        libavfilter-dev \
        libswscale-dev \
        libavutil-dev \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /src
COPY deng-fast.c /src/
RUN gcc -O3 -pthread -Wall -Wextra /src/deng-fast.c \
        -lavformat -lavcodec -lavfilter -lswscale -lavutil -lm \
        -o /usr/local/bin/deng-fast

FROM debian:bookworm-slim

ENV DEBIAN_FRONTEND=noninteractive \
    LIBVA_DRIVER_NAME=i965 \
    DENG_VAAPI_DEVICE=/dev/dri/renderD128 \
    PYTHONUNBUFFERED=1

RUN apt-get update && apt-get install -y --no-install-recommends \
        ca-certificates \
        curl \
        ffmpeg \
        intel-media-va-driver \
        i965-va-driver \
        libva2 \
        vainfo \
        python3 \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /app
COPY --from=builder /usr/local/bin/deng-fast /usr/local/bin/deng-fast
COPY scan-nas.py nas-matcher.py deng-notify.py entrypoint.sh /app/
RUN chmod +x /usr/local/bin/deng-fast /app/entrypoint.sh /app/scan-nas.py /app/nas-matcher.py /app/deng-notify.py

EXPOSE 8788
ENTRYPOINT ["/app/entrypoint.sh"]
