package forge;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;

class TriageTest {
    static EmbeddedPostgres pg;
    static Forge forge;
    static Triage triage;

    @BeforeAll static void init() throws Exception {
        pg=Database.open(Files.createTempDirectory(Path.of("target"),"triage-pg"));
        forge=new Forge(pg.getPostgresDatabase(),Files.createTempDirectory(Path.of("target"),"triage-files"));
        triage=new Triage(forge);
    }
    @AfterAll static void end() throws Exception {if(pg!=null)pg.close();}
    UUID job() throws Exception {
        UUID id=forge.schedule(new Forge.Input(Schema.Format.CSV, 3400,0));
        forge.run(id);
        return id;
    }

    @Test void auditAndIdempotency()throws Exception {
        UUID id=job();
        var snapshot=triage.page(id,0,25,"","",false);
        var record=forge.db.queryForMap("SELECT * FROM outcome WHERE job=? AND line_no=17",id);
        var correction=new Triage.Correction(UUID.randomUUID(),id,17,"A000017",123);
        try(var pool=Executors.newFixedThreadPool(4)){
            var results=new ArrayList<Future<Boolean>>();
            for(int i=0;i<12;i++)results.add(pool.submit(()->triage.correct(correction)));
            int applied=0;
            for(var f:results)if(f.get())applied++;
            assertEquals(1,applied);
        }
        var reopened=new Triage(forge);
        assertFalse(reopened.correct(correction));
        assertThrows(Triage.Conflict.class,()->reopened.correct(
                new Triage.Correction(correction.requestId(),id,34,"A000034",321)));
        assertThrows(Triage.Conflict.class,()->reopened.correct(
                new Triage.Correction(UUID.randomUUID(),id,17,"A000017",123)));
        var report=reopened.page(id,0,25,"","",true);
        assertEquals(199L,report.get("matching"));
        assertEquals(1L,report.get("corrected"));
        assertEquals(3201L,report.get("adjustedAccepted"));
        assertEquals((long)snapshot.get("units")+123,report.get("adjustedUnits"));
        assertEquals(Boolean.TRUE,report.get("reconciled"));
        assertEquals(record,forge.db.queryForMap("SELECT * FROM outcome WHERE job=? AND line_no=17",id));
    }

    @Test void stablePagesAndLiteralSearch()throws Exception {
        var id=job();
        var page=triage.page(id,190,25,"","Invalid amount",false);
        assertEquals(200L,page.get("matching"));
        assertEquals(10,((List<?>)page.get("entries")).size());
        assertEquals(1L,triage.page(id,0,25,"a000017","",false).get("matching"));
        assertEquals(0L,triage.page(id,0,25,"%","",false).get("matching"));
        assertEquals(1L,triage.jobs(0,10,id.toString(),"COMPLETE").get("matching"));
        assertThrows(IllegalArgumentException.class,()->triage.jobs(0,101,"",""));
        assertThrows(Triage.UnknownJob.class,()->triage.page(UUID.randomUUID(),0,10,"","",false));
    }

    @Test void validOnlyForQuarantinedFinishedLines()throws Exception {
        var id=forge.schedule(new Forge.Input(Schema.Format.FIXED,34,0));
        assertThrows(IllegalArgumentException.class,()->new Triage.Correction(UUID.randomUUID(),id,17,"B000017",1));
        assertThrows(IllegalArgumentException.class,()->new Triage.Correction(UUID.randomUUID(),id,17,"A000017",0));
        assertThrows(Triage.Conflict.class,()->triage.correct(new Triage.Correction(UUID.randomUUID(),id,17,"A000017",1)));
        forge.run(id);
        assertThrows(Triage.Conflict.class,()->triage.correct(new Triage.Correction(UUID.randomUUID(),id,1,"A000001",1)));
    }
}
