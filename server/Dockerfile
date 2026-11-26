# openlily server image for cloud hosts (Render, Fly, a VPS, ...).
#
# Runs Pipecat's dev runner with openlily's bot. On hosts that only proxy
# HTTP/WebSocket (like Render), clients connect over the WebSocket endpoint
# /ws-client (the Android app does this automatically for https:// servers).
#
# Required env: the API keys for your brain (default: OPENAI_API_KEY and
# CARTESIA_API_KEY). Strongly recommended: OPENLILY_ACCESS_KEY, so strangers
# can't spend your API credits. PORT is provided by the host (default 7860).
FROM python:3.11-slim

# opencv (pulled in by the WebRTC transport) needs these shared libs at import time.
RUN apt-get update \
    && apt-get install -y --no-install-recommends libgl1 libglib2.0-0 \
    && rm -rf /var/lib/apt/lists/*

RUN pip install --no-cache-dir uv==0.11.32

WORKDIR /app
ENV UV_COMPILE_BYTECODE=1 UV_LINK_MODE=copy UV_PYTHON_DOWNLOADS=never

# Dependencies first (cached layer), then the project itself. Only the base
# install: no local mic/wake-word or on-device model extras on a server.
COPY pyproject.toml uv.lock ./
RUN uv sync --frozen --no-dev --no-install-project
COPY . .
RUN uv sync --frozen --no-dev

ENV PATH="/app/.venv/bin:$PATH" PORT=7860
EXPOSE 7860

CMD ["sh", "-c", "exec openlily --mode webrtc --host 0.0.0.0 --port ${PORT}"]
