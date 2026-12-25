package dev.jarvis.agent.tools;

import dev.jarvis.shared.protocol.ToolProtocol.Error;

class ToolFailure extends RuntimeException {
    final Error code;

    ToolFailure(Error code) {
        super(code.name());
        this.code = code;
    }

    ToolFailure(Error code, String detail) {
        super(code.name() + ":" + detail);
        this.code = code;
    }
}
