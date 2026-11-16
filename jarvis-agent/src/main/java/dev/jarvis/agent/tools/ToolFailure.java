package dev.jarvis.agent.tools;

import dev.jarvis.shared.protocol.ToolProtocol.Error;

final class ToolFailure extends RuntimeException {
    final Error code;

    ToolFailure(Error code) {
        super(code.name());
        this.code = code;
    }
}
