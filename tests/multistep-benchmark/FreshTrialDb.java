import java.nio.file.*;
import java.sql.*;

public final class FreshTrialDb {
    private static final String TRIAL = "TRIAL_BENCHMARK";
    private static String proof(Statement s) throws SQLException {
        try (ResultSet r=s.executeQuery("SELECT oid::text FROM pg_database WHERE datname='"+TRIAL+"' AND datdba=current_user::regrole::oid")) {
            if (!r.next()) throw new SQLException("TRIAL_NOT_OWNED");
            return r.getString(1);
        }
    }
    public static void main(String[] args) throws Exception {
        if (args.length!=3 || !TRIAL.equals(args[1])) throw new SecurityException("WRONG_TRIAL");
        Path marker=Path.of(args[2]).toAbsolutePath().normalize();
        if (!marker.getFileName().toString().equals("trial-db.oid") ||
            !marker.getParent().toRealPath().startsWith(Path.of("D:/jarvis/.local/duet-20261225/1135-fixes").toRealPath()))
            throw new SecurityException("MARKER_SCOPE");
        boolean create="create".equals(args[0]);
        if (!create && !"drop".equals(args[0])) throw new IllegalArgumentException("ACTION");
        if (create && Files.exists(marker)) throw new SecurityException("PREVIOUS_TRIAL");
        String port=System.getenv().getOrDefault("POSTGRES_PORT","15432");
        if (!port.equals("15432")) throw new SecurityException("UNEXPECTED_PORT");
        String user=System.getenv().getOrDefault("POSTGRES_USER","jarvis");
        String pass=System.getenv("POSTGRES_PASSWORD");
        if (pass==null || pass.isEmpty()) throw new IllegalStateException("MISSING_DB_ENV");
        try(Connection c=DriverManager.getConnection("jdbc:postgresql://127.0.0.1:15432/postgres?connectTimeout=5&socketTimeout=18",user,pass);
            Statement s=c.createStatement()) {
            if (create) {
                s.execute("CREATE DATABASE "+TRIAL);
                Files.writeString(marker,proof(s),StandardOpenOption.CREATE_NEW);
                System.out.println("NEW_TRIAL_DATABASE_CREATED");
            } else {
                if(Files.isSymbolicLink(marker)||!proof(s).equals(Files.readString(marker))) throw new SecurityException("IDENTITY_CHANGED");
                s.execute("DROP DATABASE "+TRIAL);
                System.out.println("NEW_TRIAL_DATABASE_REMOVED");
            }
        }
    }
}
