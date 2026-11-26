"""A minimal WebSocket wire format for the openlily mobile client.

Used by the dev runner's plain WebSocket transport (``/ws-client``), which is the
transport that works on hosts that only proxy HTTP/WebSocket (e.g. Render), where
WebRTC media (UDP) can't get through.

Wire format, deliberately trivial so a browser/WebView can speak it without a
protobuf library:

* **binary message** -- raw little-endian PCM16 mono audio. Client -> server at
  ``IN_SAMPLE_RATE``; server -> client at ``OUT_SAMPLE_RATE``.
* **text message** -- a JSON object. RTVI messages pass through in both directions
  (``client-ready``, ``user-transcription``, ``bot-output``, ...). The server also
  sends ``{"type": "openlily-interrupt"}`` when the user barges in, so the client
  can drop audio it has buffered but not yet played.
"""

from __future__ import annotations

import json

from loguru import logger
from pipecat.frames.frames import (
    Frame,
    InputAudioRawFrame,
    InputTransportMessageFrame,
    InterruptionFrame,
    OutputAudioRawFrame,
    OutputTransportMessageFrame,
    OutputTransportMessageUrgentFrame,
)
from pipecat.serializers.base_serializer import FrameSerializer

IN_SAMPLE_RATE = 16000
OUT_SAMPLE_RATE = 24000

INTERRUPT_MESSAGE = json.dumps({"type": "openlily-interrupt"})


class PcmJsonSerializer(FrameSerializer):
    """Binary frames carry PCM16 audio; text frames carry JSON messages."""

    def __init__(self, params: FrameSerializer.InputParams | None = None):
        super().__init__(params)
        # This serializer is the RTVI delivery channel for the mobile client, so
        # don't filter RTVI messages (the base class drops them by default).
        self._params.ignore_rtvi_messages = False

    async def serialize(self, frame: Frame) -> str | bytes | None:
        if isinstance(frame, OutputAudioRawFrame):
            return frame.audio
        if isinstance(frame, (OutputTransportMessageFrame, OutputTransportMessageUrgentFrame)):
            if self.should_ignore_frame(frame):
                return None
            return json.dumps(frame.message)
        if isinstance(frame, InterruptionFrame):
            return INTERRUPT_MESSAGE
        return None

    async def deserialize(self, data: str | bytes) -> Frame | None:
        if isinstance(data, bytes):
            if len(data) % 2:
                data = data[:-1]
            return InputAudioRawFrame(audio=data, sample_rate=IN_SAMPLE_RATE, num_channels=1)
        try:
            message = json.loads(data)
        except ValueError:
            logger.warning(f"Ignoring non-JSON text message: {data[:80]!r}")
            return None
        return InputTransportMessageFrame(message=message)
