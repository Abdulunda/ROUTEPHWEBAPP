package com.mycompany.routeph1;

import java.sql.*;
import java.util.*;

/** XAMPP MySQL access through JDBC. */
public class Db {

    static String url, user, pass;

    public static void init(Properties cfg) throws Exception {
        url = cfg.getProperty("db.url");
        user = cfg.getProperty("db.user", "root");
        pass = cfg.getProperty("db.password", "");
        Class.forName("com.mysql.cj.jdbc.Driver");
        try (Connection c = get(); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS users (id INT AUTO_INCREMENT PRIMARY KEY, name VARCHAR(100) NOT NULL, email VARCHAR(150) NOT NULL UNIQUE, password_hash VARCHAR(128) NOT NULL, salt VARCHAR(64) NOT NULL, verified TINYINT(1) NOT NULL DEFAULT 0, created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
            st.execute("CREATE TABLE IF NOT EXISTS otp_codes (id INT AUTO_INCREMENT PRIMARY KEY, email VARCHAR(150) NOT NULL, code_hash VARCHAR(64) NOT NULL, expires_at DATETIME NOT NULL, attempts INT NOT NULL DEFAULT 0, created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, INDEX (email))");
            st.execute("CREATE TABLE IF NOT EXISTS comments (id INT AUTO_INCREMENT PRIMARY KEY, user_id INT NOT NULL, destination VARCHAR(50) NOT NULL, route_no INT NOT NULL, text TEXT NOT NULL, created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE)");
            st.execute("CREATE TABLE IF NOT EXISTS comment_likes (id INT AUTO_INCREMENT PRIMARY KEY, comment_id INT NOT NULL, user_id INT NOT NULL, is_read TINYINT NOT NULL DEFAULT 0, created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, UNIQUE KEY uq_like (comment_id, user_id), FOREIGN KEY (comment_id) REFERENCES comments(id) ON DELETE CASCADE, FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE)");
            st.execute("CREATE TABLE IF NOT EXISTS advisories (id INT AUTO_INCREMENT PRIMARY KEY, title VARCHAR(150) NOT NULL, body TEXT NOT NULL, created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
            st.execute("CREATE TABLE IF NOT EXISTS search_history (id INT AUTO_INCREMENT PRIMARY KEY, user_id INT NOT NULL, origin VARCHAR(255), destination VARCHAR(50) NOT NULL, route_no INT, created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE)");

            // ---- columns added in later versions (ignored if they already exist) ----
            alter(st, "ALTER TABLE users ADD COLUMN seen_advisory INT NOT NULL DEFAULT 0");
            alter(st, "ALTER TABLE users ADD COLUMN role VARCHAR(10) NOT NULL DEFAULT 'user'");
            alter(st, "ALTER TABLE users ADD COLUMN banned TINYINT NOT NULL DEFAULT 0");
            alter(st, "ALTER TABLE comments ADD COLUMN edited TINYINT NOT NULL DEFAULT 0");
            alter(st, "ALTER TABLE comments ADD COLUMN status VARCHAR(10) NOT NULL DEFAULT 'active'");
            alter(st, "ALTER TABLE advisories ADD COLUMN details TEXT NULL");
            alter(st, "ALTER TABLE advisories ADD COLUMN routes VARCHAR(255) NULL");
            alter(st, "ALTER TABLE advisories ADD COLUMN type VARCHAR(20) NOT NULL DEFAULT 'advisory'");
            alter(st, "ALTER TABLE advisories ADD COLUMN effective_from DATE NULL");
            alter(st, "ALTER TABLE advisories ADD COLUMN show_banner TINYINT NOT NULL DEFAULT 1");
            alter(st, "ALTER TABLE advisories ADD COLUMN notify TINYINT NOT NULL DEFAULT 1");

            // ---- new tables: reports + editable routes ----
            st.execute("CREATE TABLE IF NOT EXISTS comment_reports (id INT AUTO_INCREMENT PRIMARY KEY, comment_id INT NOT NULL, user_id INT NOT NULL, reason VARCHAR(40) NOT NULL, status VARCHAR(10) NOT NULL DEFAULT 'open', created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, UNIQUE KEY uq_report (comment_id, user_id), FOREIGN KEY (comment_id) REFERENCES comments(id) ON DELETE CASCADE, FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE)");
            st.execute("CREATE TABLE IF NOT EXISTS destinations (id INT AUTO_INCREMENT PRIMARY KEY, name VARCHAR(50) NOT NULL UNIQUE, sort_order INT NOT NULL DEFAULT 0)");
            st.execute("CREATE TABLE IF NOT EXISTS routes (id INT AUTO_INCREMENT PRIMARY KEY, destination_id INT NOT NULL, route_no INT NOT NULL, title VARCHAR(100) NOT NULL, summary VARCHAR(255) NOT NULL DEFAULT '', FOREIGN KEY (destination_id) REFERENCES destinations(id) ON DELETE CASCADE)");
            st.execute("CREATE TABLE IF NOT EXISTS route_steps (id INT AUTO_INCREMENT PRIMARY KEY, route_id INT NOT NULL, step_no INT NOT NULL, instruction VARCHAR(255) NOT NULL, transport VARCHAR(12) NOT NULL, lat DOUBLE NOT NULL, lng DOUBLE NOT NULL, FOREIGN KEY (route_id) REFERENCES routes(id) ON DELETE CASCADE)");

            // ---- starter advisory ----
            String details = "Attention, users Please be advised that Route 1 in Meycauayan, Bulacan, will be temporarily unavailable due to ongoing road repairs. Drivers are advised to use alternative routes until further notice.";
            try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM advisories")) {
                if (rs.next() && rs.getInt(1) == 0)
                    update("INSERT INTO advisories(title, body, details, routes) VALUES (?,?,?,?)", "Road Closure Advisory",
                        "Route Closure Advisory: Road Closure and Alternative Routes Due to Ongoing Road Repairs", details, "Bulacan:1");
            }
            update("UPDATE advisories SET details=?, routes='Bulacan:1' WHERE title='Road Closure Advisory' AND details IS NULL", details);
        }
        RouteData.seedIfEmpty();
    }

    private static void alter(Statement st, String sql) {
        try { st.execute(sql); } catch (SQLException ignore) { /* column already exists */ }
    }

    // ---- connection reuse: opening a new MySQL connection for every query is slow
    // (especially to the online database), so closed connections are kept and reused.
    private static final java.util.concurrent.ConcurrentLinkedQueue<Object[]> idle = new java.util.concurrent.ConcurrentLinkedQueue<>();
    private static final int MAX_IDLE = 8;
    private static final long CHECK_AFTER_MS = 20_000;

    public static Connection get() throws SQLException {
        Connection real = null;
        Object[] e;
        while ((e = idle.poll()) != null) {
            Connection c = (Connection) e[0];
            try {
                if (!c.isClosed() && (System.currentTimeMillis() - (Long) e[1] < CHECK_AFTER_MS || c.isValid(2))) { real = c; break; }
            } catch (SQLException ignore) { /* broken, discard */ }
            try { c.close(); } catch (SQLException ignore) { }
        }
        if (real == null) real = DriverManager.getConnection(url, user, pass);
        return wrap(real);
    }

    private static Connection wrap(Connection real) {
        java.util.concurrent.atomic.AtomicBoolean closed = new java.util.concurrent.atomic.AtomicBoolean(false);
        return (Connection) java.lang.reflect.Proxy.newProxyInstance(Db.class.getClassLoader(), new Class<?>[]{Connection.class}, (proxy, m, args) -> {
            try {
                String n = m.getName();
                if (n.equals("close")) {
                    if (closed.compareAndSet(false, true)) {
                        if (!real.isClosed() && idle.size() < MAX_IDLE) {
                            if (!real.getAutoCommit()) { real.rollback(); real.setAutoCommit(true); }
                            idle.add(new Object[]{real, System.currentTimeMillis()});
                        } else real.close();
                    }
                    return null;
                }
                if (n.equals("isClosed")) return closed.get() || real.isClosed();
                return m.invoke(real, args);
            } catch (java.lang.reflect.InvocationTargetException ex) { throw ex.getCause(); }
        });
    }

    private static void bind(PreparedStatement ps, Object[] p) throws SQLException {
        for (int i = 0; i < p.length; i++) ps.setObject(i + 1, p[i]);
    }

    public static List<Map<String, Object>> query(String sql, Object... p) throws SQLException {
        try (Connection c = get(); PreparedStatement ps = c.prepareStatement(sql)) {
            bind(ps, p);
            try (ResultSet rs = ps.executeQuery()) {
                ResultSetMetaData md = rs.getMetaData();
                List<Map<String, Object>> rows = new ArrayList<>();
                while (rs.next()) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    for (int i = 1; i <= md.getColumnCount(); i++) row.put(md.getColumnLabel(i), rs.getObject(i));
                    rows.add(row);
                }
                return rows;
            }
        }
    }

    public static Map<String, Object> one(String sql, Object... p) throws SQLException {
        List<Map<String, Object>> r = query(sql, p);
        return r.isEmpty() ? null : r.get(0);
    }

    public static int update(String sql, Object... p) throws SQLException {
        try (Connection c = get(); PreparedStatement ps = c.prepareStatement(sql)) {
            bind(ps, p);
            return ps.executeUpdate();
        }
    }

    public static long insert(String sql, Object... p) throws SQLException {
        try (Connection c = get(); PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            bind(ps, p);
            ps.executeUpdate();
            try (ResultSet k = ps.getGeneratedKeys()) {
                return k.next() ? k.getLong(1) : -1;
            }
        }
    }
}
