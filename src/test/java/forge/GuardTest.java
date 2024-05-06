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

    
}
