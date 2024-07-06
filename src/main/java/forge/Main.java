package forge;

import com.zaxxer.hikari.*;
import java.nio.file.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.boot.*;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.http.*;
import org.springframework.scheduling.annotation.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;

@EnableScheduling
@SpringBootApplication

public class Main {
    public static void main(String[] args) throws Exception { var context=SpringApplication.run(Main.class,args);
        if(Boolean.getBoolean("forge.probe")){
            try(context){
                var web=(org.springframework.boot.web.server.context.WebServerApplicationContext)context;
                Path signal=Path.of(".runtime","probe-"+testId()+"-"+ProcessHandle.current().pid());
                Files.writeString(signal,Integer.toString(web.getWebServer().getPort()),StandardOpenOption.CREATE_NEW);
                for(int i=0;i<1200 && !Files.exists(Path.of(signal+".stop"));i++) Thread.sleep(100);
            }
        } }

    static String testId(){
        var id=System.getProperty("forge.testId","");
        if(!id.matches("[0-9a-f]{32}")) throw new IllegalArgumentException();
        return id;
    }
    @Bean(destroyMethod="close") Database database() throws Exception {return new Database();}
    @Bean(destroyMethod="close") HikariDataSource dataSource(Database database) {
        var config=new HikariConfig();
        config.setDataSource(database.source);
        config.setMaximumPoolSize(8);
        config.setConnectionTimeout(3000);
        return new HikariDataSource(config);
    }
    @Bean Forge forge(DataSource ds)throws Exception{return new Forge(ds);}
}
@RestController
@RequestMapping("/api")
class Controller {
    final Forge forge;
    final Triage triage;
    Controller(Forge forge){this.forge=forge;this.triage=new Triage(forge);}

    @GetMapping("/jobs")
    Object browse(@RequestParam(name="offset",defaultValue="0") int offset,
                  @RequestParam(name="limit",defaultValue="40") int limit,
                  @RequestParam(name="q",defaultValue="") String q,
                  @RequestParam(name="state",defaultValue="") String state){
        return triage.jobs(offset,limit,q,state);
    }

    @GetMapping("/triage/{job}")
    Object triage(@PathVariable("job") UUID job,
                  @RequestParam(name="offset",defaultValue="0") int offset,
                  @RequestParam(name="limit",defaultValue="25") int limit,
                  @RequestParam(name="q",defaultValue="") String q,
                  @RequestParam(name="reason",defaultValue="") String reason,
                  @RequestParam(name="unresolved",defaultValue="false") boolean unresolved){
        return triage.page(job,offset,limit,q,reason,unresolved);
    }

    @PostMapping(value="/corrections",headers="X-Lab=local")
    Object correct(@RequestBody Triage.Correction correction){
        return Map.of("applied",triage.correct(correction));
    }

    @ExceptionHandler(Triage.Conflict.class) @ResponseStatus(HttpStatus.CONFLICT)
    void conflict(){}
    @ExceptionHandler(Triage.UnknownJob.class) @ResponseStatus(HttpStatus.NOT_FOUND)
    void missing(){}
    @ExceptionHandler(IllegalArgumentException.class) @ResponseStatus(HttpStatus.BAD_REQUEST)
    void invalid(){}
    @Scheduled(fixedDelay=1000) void schedule(){forge.tick();}
    @GetMapping("/state") Object report(){return forge.report();}
    @GetMapping("/quarantine/{id}") Object inspect(@PathVariable UUID id){
        return forge.db.queryForList("SELECT line_no,reason,raw_line FROM outcome WHERE job=? AND reason IS NOT NULL ORDER BY line_no",id);
    }
    @PostMapping(value="/jobs",headers="X-Lab=local")
    Object create(@RequestBody Forge.Input input)throws Exception{return Map.of("id",forge.schedule(input));}
    @PostMapping(value="/retry/{id}",headers="X-Lab=local")
    Object retry(@PathVariable UUID id){
        return Map.of("queued",forge.db.update("UPDATE imports SET state='QUEUED', failure=NULL WHERE id=? AND state='FAILED'",id));
    }
}


