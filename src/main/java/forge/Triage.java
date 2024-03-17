package forge;

import java.sql.Connection;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** A correction is an independent journal entry. Original outcomes are never changed. */
final class Triage {
    static final class Conflict extends RuntimeException {}
    static final class UnknownJob extends RuntimeException {}
    record Correction(UUID requestId, UUID job, int line, String code, int amount) {
        Correction {
            if (requestId == null || job == null || line < 1 || line > 50000 ||
                    code == null || code.length() != 7 || amount < 1 || amount > 99999999 ||
                    Schema.parse(Schema.Format.CSV, code + "," + amount).reason() != null)
                throw new IllegalArgumentException("Invalid correction");
        }
    }

    private final JdbcTemplate db;
    private final TransactionTemplate read;
    private final TransactionTemplate write;

    Triage(Forge forge) {
        db = forge.db;
        read = new TransactionTemplate(forge.manager);
        read.setReadOnly(true);
        read.setIsolationLevel(Connection.TRANSACTION_REPEATABLE_READ);
        write = new TransactionTemplate(forge.manager);
        db.execute("""
            CREATE TABLE IF NOT EXISTS correction(
                request_id uuid PRIMARY KEY,
                job uuid NOT NULL,
                line_no int NOT NULL CHECK (line_no BETWEEN 1 AND 50000),
                code text NOT NULL CHECK (code ~ '^A[0-9]{6}$'),
                amount int NOT NULL CHECK (amount BETWEEN 1 AND 99999999),
                corrected_at timestamptz NOT NULL DEFAULT now(),
                FOREIGN KEY(job,line_no) REFERENCES outcome(job,line_no),
                UNIQUE(job,line_no)
            )
            """);
    }

    boolean correct(Correction c) {
        return write.execute(s -> {
            int inserted = db.update("""
                INSERT INTO correction(request_id,job,line_no,code,amount)
                SELECT ?,o.job,o.line_no,?,? FROM outcome o JOIN imports i ON i.id=o.job
                WHERE o.job=? AND o.line_no=? AND o.reason IS NOT NULL AND i.state='COMPLETE'
                ON CONFLICT DO NOTHING
                """, c.requestId,c.code,c.amount,c.job,c.line);
            if (inserted == 1) return true;
            boolean same = db.queryForObject("""
                SELECT EXISTS(SELECT FROM correction
                  WHERE request_id=? AND job=? AND line_no=? AND code=? AND amount=?)
                """,Boolean.class,c.requestId,c.job,c.line,c.code,c.amount);
            if (!same) throw new Conflict();
            return false;
        });
    }

    private static void validate(int offset, int limit, String q) {
        if (offset < 0 || limit < 1 || limit > 100 || q == null || q.length() > 100 || q.indexOf(0) >= 0)
            throw new IllegalArgumentException("Invalid page");
    }

    Map<String,Object> jobs(int offset, int limit, String q, String state) {
        validate(offset,limit,q);
        if (!Set.of("","COMPLETE","RUNNING","FAILED","QUEUED").contains(state))
            throw new IllegalArgumentException("Invalid job status");
        final String where = """
             WHERE (?='' OR state=?) AND
               (?='' OR strpos(lower(id::text),lower(?))>0 OR strpos(lower(fmt),lower(?))>0)
            """;
        return read.execute(s -> {
            long count = db.queryForObject("SELECT count(*) FROM imports "+where,Long.class,state,state,q,q,q);
            var jobs = db.queryForList("WITH page AS (SELECT id,fmt,total,state,due,failure FROM imports "+where+"""
                ORDER BY due DESC,id DESC LIMIT ? OFFSET ?)
                SELECT i.*,o.*,s.checkpoints,
                   (i.state='COMPLETE' AND o.processed=i.total AND s.checkpoints=2
                   AND o.processed=o.accepted+o.rejected) AS reconciled
                FROM page i CROSS JOIN LATERAL (
                    SELECT count(*) processed,count(amount) accepted,count(reason) rejected,
                           coalesce(sum(amount),0) units FROM outcome WHERE job=i.id
                ) o CROSS JOIN LATERAL (
                    SELECT count(*) checkpoints FROM segment WHERE job=i.id AND cursor_at=stop_at
                ) s ORDER BY i.due DESC,i.id DESC
                """, state,state,q,q,q,limit,offset);
            return Map.of("matching",count,"entries",jobs);
        });
    }

    Map<String,Object> page(UUID id, int offset, int limit, String q, String reason, boolean unresolved) {
        validate(offset,limit,q);
        validate(0,1,reason);
        return read.execute(s -> {
            var jobs = db.queryForList("SELECT state,total,(SELECT count(*) FROM segment WHERE job=imports.id AND cursor_at=stop_at) AS checkpoints FROM imports WHERE id=?",id);
            if (jobs.isEmpty()) throw new UnknownJob();
            var result = new LinkedHashMap<String,Object>(jobs.getFirst());
            result.put("job",id);
            var summary = db.queryForMap("""
                SELECT count(*) processed, count(o.amount) accepted, count(o.reason) rejected,
                       coalesce(sum(o.amount),0) units, count(c.request_id) corrected,
                       coalesce(sum(c.amount),0) additions,
                       count(*) FILTER(WHERE o.reason IS NOT NULL AND c.request_id IS NULL) remaining,
                       count(coalesce(o.amount,c.amount)) AS "adjustedAccepted",
                       coalesce(sum(coalesce(o.amount,c.amount)),0) AS "adjustedUnits"
                FROM outcome o LEFT JOIN correction c USING(job,line_no) WHERE o.job=?
                """, id);
            long processed=(long)summary.get("processed"), accepted=(long)summary.get("accepted");
            long corrected=(long)summary.get("corrected"), remaining=(long)summary.get("remaining");
            long adjusted=(long)summary.get("adjustedAccepted");
            long additions=(long)summary.remove("additions");
            result.putAll(summary);
            result.put("reconciled","COMPLETE".equals(result.get("state")) && processed==(int)result.get("total")
                    && (long)result.get("checkpoints")==2 && adjusted+remaining==processed && accepted+corrected==adjusted
                    && (long)summary.get("units")+additions==(long)summary.get("adjustedUnits"));
            result.put("reasons",db.queryForList("""
                SELECT reason,count(*) AS count FROM outcome WHERE job=? AND reason IS NOT NULL
                GROUP BY reason ORDER BY count(*) DESC,reason
                """,id));

            // Literal substring search, so user-entered % and _ are ordinary data.
            String filter = """
                FROM outcome o LEFT JOIN correction c USING(job,line_no)
                WHERE o.job=? AND o.reason IS NOT NULL AND (?='' OR o.reason=?)
                    AND (NOT ? OR c.request_id IS NULL)
                    AND (?='' OR strpos(lower(coalesce(o.raw_line,'')),lower(?))>0
                           OR strpos(o.line_no::text,?)>0 OR strpos(lower(coalesce(c.code,'')),lower(?))>0)
                """;
            result.put("matching",db.queryForObject("SELECT count(*) "+filter,Long.class,
                    id,reason,reason,unresolved,q,q,q,q));
            result.put("entries",db.queryForList("""
                SELECT o.line_no,o.reason,o.raw_line,(c.request_id IS NOT NULL) AS corrected,
                       c.code,c.amount,c.request_id,to_char(c.corrected_at AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS.MS"Z"') AS corrected_at
                """+filter+" ORDER BY o.line_no LIMIT ? OFFSET ?",
                    id,reason,reason,unresolved,q,q,q,q,limit,offset));
            return result;
        });
    }
}
