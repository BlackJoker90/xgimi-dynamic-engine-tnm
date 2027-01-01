FROM debian:bookworm-slim

ENV DEBIAN_FRONTEND=noninteractive \
    LIBVA_DRIVER_NAME=i965 \
    DENG_VAAPI_DEVICE=/dev/dri/renderD128 \
    PYTHONUNBUFFERED=1

RUN apt-get update && apt-get install -y --no-install-recommends \
        ca-certificates \
        curl \
        ffmpeg \
        gcc \
        libc6-dev \
        libavformat-dev \
        libavcodec-dev \
        libswscale-dev \
        libavutil-dev \
        intel-media-va-driver \
        i965-va-driver \
        libva2 \
        vainfo \
        python3 \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /app
COPY deng-fast.c scan-nas.py nas-matcher.py entrypoint.sh /app/

RUN gcc -O3 -pthread -Wall -Wextra /app/deng-fast.c \
        -lavformat -lavcodec -lswscale -lavutil -lm \
        -o /usr/local/bin/deng-fast \
    && chmod +x /usr/local/bin/deng-fast /app/entrypoint.sh /app/scan-nas.py /app/nas-matcher.py \
    && apt-get purge -y --auto-remove gcc libc6-dev libavformat-dev libavcodec-dev libswscale-dev libavutil-dev \
    && rm -rf /var/lib/apt/lists/*

EXPOSE 8788
ENTRYPOINT ["/app/entrypoint.sh"]
