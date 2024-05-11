package forge;

import java.nio.file.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GuardTest {
    @Test void strictLines() {
        var valid=Schema.generate(Schema.Format.JSONL,1);
        for(String malformed:new String[]{valid+" "+valid,
                "{\"code\":\"A000001\",\"amount\":1,\"amount\":2}",
                "{\"code\":\"A000001\",\"amount\":1.0}",
                " ".repeat(129)+valid})
            assertNotNull(Schema.parse(Schema.Format.JSONL,malformed).reason());
        for(String malformed:new String[]{"A000001,123456789","A000001,-1","A000001,1,2",
                "A000001,０１","A000001,00000000","=SUM(1),20"})
            assertNotNull(Schema.parse(Schema.Format.CSV,malformed).reason());
        assertEquals(99999999,Schema.parse(Schema.Format.FIXED,"A00000199999999").amount());
    }

    @Test void restartDoesNotSkipOrTrustModifiedRows() throws Exception {
        try(var pg=Database.open(Files.createTempDirectory(Path.of("target"),"guard"))){
            var app=new Forge(pg.getPostgresDatabase(),Files.createTempDirectory(Path.of("target"),"input"));
            UUID id=app.schedule(new Forge.Input(Schema.Format.CSV,201,0));
            app.db.update("UPDATE segment SET cursor_at=1 WHERE job=? AND part=0",id);
            app.tick();
            assertEquals("FAILED",app.report().getFirst().get("state"));
            assertEquals(0L,app.report().getFirst().get("processed"));
            app.db.update("UPDATE segment SET cursor_at=0 WHERE job=? AND part=0",id);
            app.run(id);
            var report=app.report().getFirst();
            assertEquals(true,report.get("reconciled"));
            assertEquals(2L,report.get("checkpoints"));
            assertEquals(11L,report.get("rejected"));
            app.db.update("UPDATE outcome SET amount=900 WHERE job=? AND line_no=1",id);
            assertThrows(IllegalStateException.class,()->app.run(id));
        }
    }
}
