package dev.jarvis.server.chat;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

@Repository
class ReplyPresentationStore {
    private final JdbcClient jdbc;
    ReplyPresentationStore(JdbcClient jdbc){this.jdbc=jdbc;}
    void save(UUID owner,UUID request,String content,String brief) {
        int updated=jdbc.sql("""
            INSERT INTO reply_presentations(request_id,brief,reply_sha256)
            SELECT r.id,?,? FROM ai_requests r JOIN conversations c ON c.id=r.conversation_id WHERE r.id=? AND c.owner_id=?
            ON CONFLICT(request_id) DO UPDATE SET brief=EXCLUDED.brief,reply_sha256=EXCLUDED.reply_sha256
            """).params(brief,digest(content),request,owner).update();
        if(updated!=1)throw new IllegalStateException("Reply presentation owner mismatch");
    }
    String brief(UUID owner,UUID request,String content) {
        if(content==null)return null;
        return jdbc.sql("""
            SELECT p.brief FROM reply_presentations p JOIN ai_requests r ON r.id=p.request_id
            JOIN conversations c ON c.id=r.conversation_id WHERE r.id=? AND c.owner_id=? AND p.reply_sha256=?
            """).params(request,owner,digest(content)).query(String.class).optional().orElse(null);
    }
    private static String digest(String value) {
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}
        catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
}
