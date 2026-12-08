package io.github.shubhkumar1.gatekeeper.management.release;

import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Profile("releases")
public class ReleaseStore {
    public record Release(long revision, String destination, String action, OffsetDateTime createdAt) {}
    private static final RowMapper<Release> ROW = (rs, i) -> new Release(rs.getLong("revision"),
            rs.getString("destination"), rs.getString("action"), rs.getObject("created_at", OffsetDateTime.class));
    private final JdbcTemplate db;

    public ReleaseStore(JdbcTemplate db) {
        this.db = db;
    }

    public List<Release> history() {
        return db.query("SELECT * FROM route_release ORDER BY revision DESC", ROW);
    }

    public Release current() {
        return db.queryForObject("SELECT * FROM route_release ORDER BY revision DESC LIMIT 1", ROW);
    }

    @Transactional
    public Release publish(long expected, String destination, boolean rollback) {
        Release current = current();
        if (current.revision() != expected) throw conflict();
        if (rollback) {
            if (expected <= 1) throw new ResponseStatusException(HttpStatus.CONFLICT, "No previous release");
            destination = db.queryForObject("SELECT destination FROM route_release WHERE revision = ?",
                    String.class, expected - 1);
        }
        if (!"orders-v1".equals(destination) && !"orders-v2".equals(destination))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown destination");
        if (destination.equals(current.destination()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Destination is already active");
        try {
            db.update("INSERT INTO route_release (revision, destination, action) VALUES (?, ?, ?)",
                    expected + 1, destination, rollback ? "Rollback" : "Published");
        } catch (DuplicateKeyException concurrentPublish) {
            throw conflict();
        }
        return current();
    }

    private ResponseStatusException conflict() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "The active release changed. Refresh and retry.");
    }
}
