package com.mycompany.routeph1;

import com.sun.net.httpserver.HttpExchange;
import java.util.*;
import static com.mycompany.routeph1.WebServer.*;

/** Admin-only endpoints (/api/admin/...). Every call checks that the logged-in user has role = admin. */
public class AdminApi {

    static final List<String> MODES = Arrays.asList("train", "walk", "bus", "jeep", "tricycle", "ebike");

    static Object handle(HttpExchange ex, String key, Map<String, String> q) throws Exception {
        needAdmin(ex);
        switch (key) {
            case "GET /admin/stats": return stats();

            // ---- routes ----
            case "GET /admin/routes": return routeTree();
            case "POST /admin/destination": return addDestination(body(ex));
            case "POST /admin/destination/delete": return deleteDestination(intOf(body(ex).get("id")));
            case "POST /admin/route/save": return saveRoute(Json.parseAny(raw(ex)));
            case "POST /admin/route/delete": return deleteRoute(intOf(body(ex).get("id")));

            // ---- comment moderation ----
            case "GET /admin/comments": return comments(q.getOrDefault("tab", "reported"));
            case "POST /admin/comment/keep": {
                Db.update("UPDATE comment_reports SET status='kept' WHERE comment_id=? AND status='open'", intOf(body(ex).get("id")));
                return Json.obj("ok", true);
            }
            case "POST /admin/comment/remove": return removeComment(intOf(body(ex).get("id")));
            case "POST /admin/comment/restore": {
                Db.update("UPDATE comments SET status='active' WHERE id=?", intOf(body(ex).get("id")));
                return Json.obj("ok", true);
            }

            // ---- users ----
            case "GET /admin/users": return Db.query(
                "SELECT u.id, u.name, u.email, u.role, u.banned, u.verified, u.created_at AS at, " +
                " (SELECT COUNT(*) FROM comments c WHERE c.user_id=u.id) AS comments FROM users u ORDER BY u.id DESC");
            case "POST /admin/user/ban": {
                Map<String, String> b = body(ex);
                int uid = intOf(b.get("userId"));
                if (Db.update("UPDATE users SET banned=1 WHERE id=? AND role<>'admin'", uid) == 0) throw new ApiException(400, "That user cannot be banned.");
                kickUser(uid);
                if (intOf(b.get("commentId")) > 0) removeComment(intOf(b.get("commentId")));
                return Json.obj("ok", true);
            }
            case "POST /admin/user/unban": {
                Db.update("UPDATE users SET banned=0 WHERE id=?", intOf(body(ex).get("userId")));
                return Json.obj("ok", true);
            }

            // ---- updates (advisory / route change / general) ----
            case "GET /admin/updates": return Db.query(
                "SELECT id, type, title, body, details, routes, effective_from AS effective, show_banner AS banner, notify, created_at AS at FROM advisories ORDER BY id DESC LIMIT 50");
            case "POST /admin/update": return publishUpdate(body(ex));
            case "POST /admin/update/delete": {
                Db.update("DELETE FROM advisories WHERE id=?", intOf(body(ex).get("id")));
                return Json.obj("ok", true);
            }
        }
        throw new ApiException(404, "Not found");
    }

    static String raw(HttpExchange ex) throws java.io.IOException {
        return new String(ex.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
    }

    // ------------------------------------------------------------ dashboard
    static Object stats() throws Exception {
        Object users = Db.one("SELECT COUNT(*) c FROM users WHERE role<>'admin'").get("c");
        Object comments = Db.one("SELECT COUNT(*) c FROM comments WHERE status='active'").get("c");
        Object reported = Db.one("SELECT COUNT(DISTINCT r.comment_id) c FROM comment_reports r JOIN comments c ON c.id=r.comment_id WHERE r.status='open' AND c.status='active'").get("c");
        Object routes = Db.one("SELECT COUNT(*) c FROM routes").get("c");
        String cols = "SELECT c.id, u.name AS user, c.destination, " + RT + " AS routeTitle, c.created_at AS at FROM comments c JOIN users u ON u.id=c.user_id ";
        return Json.obj("users", users, "comments", comments, "reported", reported, "routes", routes,
            "latest", Db.query(cols + "WHERE c.status='active' ORDER BY c.id DESC LIMIT 6"),
            "needsReview", Db.query(cols + "WHERE c.status='active' AND EXISTS (SELECT 1 FROM comment_reports r WHERE r.comment_id=c.id AND r.status='open') ORDER BY c.id DESC LIMIT 6"));
    }

    // ------------------------------------------------------------ routes
    static Object routeTree() throws Exception {
        List<Object> out = new ArrayList<>();
        for (Map<String, Object> d : Db.query("SELECT id, name FROM destinations ORDER BY sort_order, id")) {
            List<Object> routes = new ArrayList<>();
            for (Map<String, Object> r : Db.query("SELECT id, route_no, title, summary FROM routes WHERE destination_id=? ORDER BY route_no, id", d.get("id"))) {
                List<Object> steps = new ArrayList<>();
                for (Map<String, Object> s : Db.query("SELECT instruction, transport, lat, lng FROM route_steps WHERE route_id=? ORDER BY step_no", r.get("id")))
                    steps.add(Json.obj("text", s.get("instruction"), "mode", s.get("transport"), "lat", s.get("lat"), "lng", s.get("lng")));
                routes.add(Json.obj("id", r.get("id"), "no", r.get("route_no"), "title", r.get("title"), "summary", r.get("summary"), "steps", steps));
            }
            out.add(Json.obj("id", d.get("id"), "name", d.get("name"), "routes", routes));
        }
        return out;
    }

    static Object addDestination(Map<String, String> b) throws Exception {
        String name = clip(b.get("name"), 50);
        if (name.isEmpty()) throw new ApiException(400, "Please enter a destination name.");
        if (RouteData.canonical(name) != null) throw new ApiException(409, "That destination already exists.");
        Object max = Db.one("SELECT COALESCE(MAX(sort_order),0) m FROM destinations").get("m");
        long id = Db.insert("INSERT INTO destinations(name, sort_order) VALUES (?,?)", name, ((Number) max).intValue() + 1);
        return Json.obj("ok", true, "id", id);
    }

    static Object deleteDestination(int id) throws Exception {
        Map<String, Object> d = Db.one("SELECT name FROM destinations WHERE id=?", id);
        if (d == null) throw new ApiException(404, "Destination not found.");
        Db.update("DELETE FROM comments WHERE destination=?", d.get("name"));
        Db.update("DELETE FROM destinations WHERE id=?", id);   // routes + steps are removed by cascade
        return Json.obj("ok", true);
    }

    @SuppressWarnings("unchecked")
    static Object saveRoute(Object parsed) throws Exception {
        if (!(parsed instanceof Map)) throw new ApiException(400, "Bad request.");
        Map<String, Object> b = (Map<String, Object>) parsed;
        int id = num(b.get("id")), destId = num(b.get("destinationId"));
        String title = clip(str(b.get("title")), 100), summary = clip(str(b.get("summary")), 255);
        if (title.isEmpty()) throw new ApiException(400, "Please enter a route name.");
        if (!(b.get("steps") instanceof List) || ((List<Object>) b.get("steps")).isEmpty()) throw new ApiException(400, "Add at least one step.");
        List<Object> steps = (List<Object>) b.get("steps");

        if (id > 0) {
            if (Db.update("UPDATE routes SET title=?, summary=? WHERE id=?", title, summary, id) == 0 && Db.one("SELECT id FROM routes WHERE id=?", id) == null)
                throw new ApiException(404, "Route not found.");
            Db.update("DELETE FROM route_steps WHERE route_id=?", id);
        } else {
            if (Db.one("SELECT id FROM destinations WHERE id=?", destId) == null) throw new ApiException(400, "Choose a destination first.");
            Object max = Db.one("SELECT COALESCE(MAX(route_no),0) m FROM routes WHERE destination_id=?", destId).get("m");
            id = (int) Db.insert("INSERT INTO routes(destination_id, route_no, title, summary) VALUES (?,?,?,?)", destId, ((Number) max).intValue() + 1, title, summary);
        }
        double lat = RouteData.ORIGIN[0], lng = RouteData.ORIGIN[1];   // a new step starts at the previous step's pin
        int n = 1;
        for (Object o : steps) {
            if (!(o instanceof Map)) continue;
            Map<String, Object> s = (Map<String, Object>) o;
            String text = clip(str(s.get("text")), 255), mode = str(s.get("mode"));
            if (text.isEmpty()) throw new ApiException(400, "Step " + n + " is empty.");
            if (!MODES.contains(mode)) mode = "walk";
            double la = dbl(s.get("lat")), lo = dbl(s.get("lng"));
            if (la != 0 && lo != 0) { lat = la; lng = lo; }
            Db.insert("INSERT INTO route_steps(route_id, step_no, instruction, transport, lat, lng) VALUES (?,?,?,?,?,?)", id, n++, text, mode, lat, lng);
        }
        return Json.obj("ok", true, "id", id);
    }

    static Object deleteRoute(int id) throws Exception {
        Map<String, Object> r = Db.one("SELECT r.route_no, d.name FROM routes r JOIN destinations d ON d.id=r.destination_id WHERE r.id=?", id);
        if (r == null) throw new ApiException(404, "Route not found.");
        Db.update("DELETE FROM comments WHERE destination=? AND route_no=?", r.get("name"), r.get("route_no"));
        Db.update("DELETE FROM routes WHERE id=?", id);
        return Json.obj("ok", true);
    }

    // ------------------------------------------------------------ comments
    static Object comments(String tab) throws Exception {
        String cond = "reported".equals(tab)
            ? "c.status='active' AND EXISTS (SELECT 1 FROM comment_reports r WHERE r.comment_id=c.id AND r.status='open')"
            : "removed".equals(tab) ? "c.status='removed'" : "c.status='active'";
        List<Map<String, Object>> items = Db.query(
            "SELECT c.id, c.user_id AS userId, u.name AS user, u.banned AS banned, c.text, c.status, c.destination, c.route_no AS routeNo, " + RT + " AS routeTitle, c.created_at AS at, " +
            " (SELECT GROUP_CONCAT(DISTINCT r.reason SEPARATOR '|') FROM comment_reports r WHERE r.comment_id=c.id AND r.status='open') AS reasons " +
            "FROM comments c JOIN users u ON u.id=c.user_id WHERE " + cond + " ORDER BY c.id DESC LIMIT 100");
        for (Map<String, Object> c : items) {
            String r = (String) c.get("reasons");
            c.put("reasons", r == null || r.isEmpty() ? new ArrayList<>() : Arrays.asList(r.split("\\|")));
            c.put("banned", truthy(c.get("banned")));
        }
        return Json.obj("items", items,
            "counts", Json.obj(
                "reported", Db.one("SELECT COUNT(*) c FROM comments c WHERE c.status='active' AND EXISTS (SELECT 1 FROM comment_reports r WHERE r.comment_id=c.id AND r.status='open')").get("c"),
                "all", Db.one("SELECT COUNT(*) c FROM comments WHERE status='active'").get("c"),
                "removed", Db.one("SELECT COUNT(*) c FROM comments WHERE status='removed'").get("c")));
    }

    static Object removeComment(int id) throws Exception {
        Db.update("UPDATE comments SET status='removed' WHERE id=?", id);
        Db.update("UPDATE comment_reports SET status='resolved' WHERE comment_id=? AND status='open'", id);
        return Json.obj("ok", true);
    }

    // ------------------------------------------------------------ updates
    static Object publishUpdate(Map<String, String> b) throws Exception {
        String type = b.getOrDefault("type", "advisory");
        String title = clip(b.get("title"), 150), details = clip(b.get("details"), 2000), routes = clip(b.get("routes"), 255);
        String eff = clip(b.get("effectiveFrom"), 10);
        boolean banner = true, notify = true;
        String shortText;
        switch (type) {
            case "advisory":
                if (title.isEmpty() || details.isEmpty()) throw new ApiException(400, "Please add a headline and the details.");
                shortText = shorten(details);
                break;
            case "route_change":
                if (routes.isEmpty()) throw new ApiException(400, "Choose the route to change.");
                if (title.isEmpty()) title = "Route change";
                shortText = clip(b.get("change"), 200);
                if (shortText.isEmpty() && details.isEmpty()) throw new ApiException(400, "Describe what changes.");
                if (shortText.isEmpty()) shortText = shorten(details);
                if (details.isEmpty()) details = shortText;
                break;
            case "general":
                if (title.isEmpty() || details.isEmpty()) throw new ApiException(400, "Please add a headline and a message.");
                shortText = shorten(details);
                routes = "";
                banner = "true".equals(b.get("banner"));
                notify = "true".equals(b.get("notify"));
                if (!banner && !notify) throw new ApiException(400, "Choose where this update should appear.");
                break;
            default:
                throw new ApiException(400, "Unknown update type.");
        }
        if (!eff.matches("\\d{4}-\\d{2}-\\d{2}")) eff = null;
        long id = Db.insert("INSERT INTO advisories(type,title,body,details,routes,effective_from,show_banner,notify) VALUES (?,?,?,?,?,?,?,?)",
                type, title, shortText, details, routes, eff, banner ? 1 : 0, notify ? 1 : 0);
        return Json.obj("ok", true, "id", id);
    }

    static String shorten(String s) {
        return s.length() <= 110 ? s : s.substring(0, 107).trim() + "...";
    }

    static String str(Object o) { return o == null ? "" : o instanceof Double && ((Double) o) % 1 == 0 ? String.valueOf(((Double) o).longValue()) : o.toString(); }
    static int num(Object o) { return o instanceof Number ? ((Number) o).intValue() : intOf(str(o)); }
    static double dbl(Object o) { return o instanceof Number ? ((Number) o).doubleValue() : 0; }
}
