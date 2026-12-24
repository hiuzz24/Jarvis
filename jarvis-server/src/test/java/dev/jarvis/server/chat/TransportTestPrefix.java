package dev.jarvis.server.chat;
/** Inert transport fixture for tests of retired providers. */
@org.springframework.stereotype.Component
final class TransportTestPrefix {
    static TransportTestPrefix legacy(){return new TransportTestPrefix();}
    String message(String provider,String catalog){return "Test-only transport data "+catalog;}
}
