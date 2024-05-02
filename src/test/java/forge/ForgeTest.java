package forge;

import java.util.*;
import java.util.concurrent.*;
import java.nio.file.*;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

class ForgeTest {
    static EmbeddedPostgres pg;
    static com.zaxxer.hikari.HikariDataSource pool;
    static Forge app;
    @BeforeAll static void init()throws Exception {
        pg=Database.open(Files.createTempDirectory(Path.of("target"),"test"));
        pool=new com.zaxxer.hikari.HikariDataSource();
        pool.setDataSource(pg.getPostgresDatabase());
        pool.setMaximumPoolSize(8);
        app=new Forge(pool,Files.createTempDirectory(Path.of("target"),"inbox"));
    }
    @AfterAll static void end()throws Exception{
        if(pool!=null)pool.close();
        if(pg!=null)pg.close();
    }
    long count(String sql){return app.db.queryForObject(sql,Long.class);}
    @BeforeEach void reset(){app.db.execute("TRUNCATE imports,segment,outcome");}
    @Test void schema(){
        for(var format:Schema.Format.values()){
            assertNotNull(Schema.parse(format,"broken").reason());
            assertNotNull(Schema.parse(format,Schema.generate(format,17)).reason());
            assertEquals(2,Schema.parse(format,Schema.generate(format,1)).amount());
        }
        assertThrows(IllegalArgumentException.class,()->new Forge.Input(Schema.Format.CSV,1,0));
        assertThrows(IllegalArgumentException.class,()->new Forge.Input(Schema.Format.CSV,100,-1));
    }
    @Test void delayed()throws Exception{
        UUID id=app.schedule(new Forge.Input(Schema.Format.CSV,25,3600));
        app.tick();assertEquals(0,count("select count(*) from outcome"));
        Files.writeString(app.file(id),"corruption",StandardOpenOption.APPEND);
        app.db.execute("UPDATE imports SET due=now()");
        app.tick();
        assertEquals(1,count("select count(*) from imports where state='FAILED'"));
        assertEquals(0,count("select count(*) from outcome"));
    }
    @Test void reconcile()throws Exception{
        for(var format:Schema.Format.values()){
            UUID id=app.schedule(new Forge.Input(format,201,0));
            app.run(id);app.run(id);
            assertEquals(201,app.db.queryForObject("select count(*) from outcome where job=?",Integer.class,id));
        }
        assertEquals(33,count("SELECT count(reason) FROM outcome"));
        assertEquals(3,count("SELECT count(*) FROM imports WHERE state='COMPLETE'"));
        assertEquals(3L*java.util.stream.IntStream.rangeClosed(1,201).filter(i->i%17!=0).map(i->i+1).sum(),
            count("SELECT sum(amount) FROM outcome"));
    }
    int launch(UUID id,String mode)throws Exception{
        var child=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),"-cp",
            System.getProperty("surefire.test.class.path",System.getProperty("java.class.path")),
            CrashWorker.class.getName(),String.valueOf(pg.getPort()),app.root.toAbsolutePath().toString(),
            id.toString(),mode).redirectErrorStream(true).redirectOutput(Path.of("target",mode+".log").toFile()).start();
        assertTrue(child.waitFor(75,TimeUnit.SECONDS));return child.exitValue();
    }
    @Test void crash()throws Exception{
        UUID id=app.schedule(new Forge.Input(Schema.Format.JSONL,1000,0));
        assertEquals(74,launch(id,"interrupt"));
        assertEquals(100,count("select cursor_at from segment where part=0 for update"));
        assertEquals(100,count("select count(*) from outcome where line_no<=500"));
        assertEquals(0,launch(id,"resume"));
        assertEquals(1000,count("select count(distinct line_no) from outcome"));
        assertEquals(58,count("select count(reason) from outcome"));
        assertEquals(1,count("select count(*) from imports where state='COMPLETE'"));
    }
    @Test @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named="full",matches="true")
    void load()throws Exception{
        var samples=new ConcurrentLinkedQueue<Long>();
        var measured=new Forge(pool,app.root){
            @Override void recordTime(long n){samples.add(n);}
        };
        var job=measured.schedule(new Forge.Input(Schema.Format.JSONL,20000,0));
        long start=System.nanoTime();
        measured.run(job);
        Files.writeString(Path.of("target","wall.txt"),String.valueOf(System.nanoTime()-start));
        assertEquals(200,samples.size());
        assertEquals(20000,count("SELECT count(*) FROM outcome"));
        var rows=new ArrayList<String>();rows.add("elapsed_ns");samples.forEach(n->rows.add(n.toString()));
        Files.write(Path.of("target","hot.csv"),rows);
    }
}
