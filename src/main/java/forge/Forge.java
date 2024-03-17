package forge;

import java.util.*;
import java.util.concurrent.*;
import java.nio.file.*;
import java.security.MessageDigest;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.batch.core.repository.support.ResourcelessJobRepository;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;

class Forge {
    final JdbcTemplate db;
    final DataSourceTransactionManager manager;
    final Path root;
    Forge(DataSource ds)throws Exception{
        this(ds,Path.of(".runtime",Boolean.getBoolean("forge.probe")?"inbox-"+Main.testId():"inbox"));
    }
    Forge(DataSource ds,Path path)throws Exception{
        db=new JdbcTemplate(ds);
        manager=new DataSourceTransactionManager(ds);
        root=Files.createDirectories(path);
        db.execute("""
          CREATE TABLE IF NOT EXISTS imports(
            id uuid PRIMARY KEY,fmt text NOT NULL,total int NOT NULL,digest text NOT NULL,due timestamptz NOT NULL,
            state text NOT NULL DEFAULT 'QUEUED');
          ALTER TABLE imports ADD COLUMN IF NOT EXISTS failure text;
          CREATE INDEX IF NOT EXISTS import_due ON imports(due DESC,id DESC);
          CREATE INDEX IF NOT EXISTS import_pending ON imports(due,id) WHERE state IN ('QUEUED','RUNNING');
          CREATE TABLE IF NOT EXISTS segment(
            job uuid REFERENCES imports,part int,cursor_at int NOT NULL,stop_at int NOT NULL,
            PRIMARY KEY(job,part),CHECK(cursor_at<=stop_at));
          CREATE TABLE IF NOT EXISTS outcome(
            job uuid REFERENCES imports,line_no int,code text,amount int,reason text,raw_line text,
            PRIMARY KEY(job,line_no),CHECK((amount IS NULL)<>(reason IS NULL)));
          """);
    }
    record Input(Schema.Format format,int rows,int delay){
        Input{if(format==null||rows<2||rows>50000||delay<0||delay>86400)throw new IllegalArgumentException();}
    }
    static String hash(byte[] data)throws Exception{
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
    }
    Path file(UUID id){return root.resolve(id+".txt");}
    UUID schedule(Input request)throws Exception{
        UUID id=UUID.randomUUID();
        var data=new StringBuilder();
        for(int i=1;i<=request.rows;i++)data.append(Schema.generate(request.format,i)).append('\n');
        var bytes=data.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Files.write(file(id),bytes,StandardOpenOption.CREATE_NEW);
        String digest=hash(bytes);
        new TransactionTemplate(manager).executeWithoutResult(s->{
            db.update("INSERT INTO imports(id,fmt,total,digest,due) VALUES(?,?,?,?,now()+? * interval '1 second')",
                id,request.format.name(),request.rows,digest,request.delay);
            db.update("INSERT INTO segment VALUES(?,0,0,?),(?,1,?,?)",id,request.rows/2,id,request.rows/2,request.rows);
        });
        return id;
    }
    void run(UUID id)throws Exception {
        var job=db.queryForMap("SELECT * FROM imports WHERE id=?",id);
        int total=(int)job.get("total");
        if(total<2||total>50000)throw new IllegalStateException("Invalid expected count");
        byte[] data;
        try(var input=Files.newInputStream(file(id),LinkOption.NOFOLLOW_LINKS)){
            data=input.readNBytes(total*128+1);
        }
        if(data.length>total*128)throw new IllegalStateException("Input size exceeds contract");
        if(!hash(data).equals(job.get("digest")))throw new IllegalStateException("Input changed");
        var text=java.nio.charset.StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(data));
        var rows=text.toString().lines().toList();
        if(rows.size()!=total)throw new IllegalStateException("Incorrect input count");
        var format=Schema.Format.valueOf((String)job.get("fmt"));
        verifyCheckpoint(id,rows,format);
        if("COMPLETE".equals(job.get("state")))return;
        db.update("UPDATE imports SET state='RUNNING',failure=NULL WHERE id=?",id);
        try(var workers=Executors.newFixedThreadPool(2)){
            var tasks=new ArrayList<Future<Void>>();
            for(int i=0;i<2;i++){
                int part=i;
                tasks.add(workers.submit(()->{partition(id,part,rows,format);return null;}));
            }
            for(var task:tasks)task.get();
        }
        int n=db.update("""
            UPDATE imports SET state='COMPLETE',failure=NULL WHERE id=?
             AND total=(SELECT count(*) FROM outcome WHERE job=? AND line_no BETWEEN 1 AND imports.total)
             AND 2=(SELECT count(*) FROM segment WHERE job=? AND cursor_at=stop_at)
            """,id,id,id);
        if(n!=1)throw new IllegalStateException("Count mismatch");
    }
    // A restart cannot silently accept a skipped row or a modified committed prefix.
    private void verifyCheckpoint(UUID id,List<String> rows,Schema.Format format){
        new TransactionTemplate(manager).executeWithoutResult(status->{
            var ranges=db.queryForList("SELECT * FROM segment WHERE job=? ORDER BY part FOR UPDATE",id);
            if(ranges.size()!=2)throw new IllegalStateException("Missing partition");
            int middle=rows.size()/2;
            int[] done=new int[2];
            for(int part=0;part<2;part++){
                var range=ranges.get(part);
                int end=part==0?middle:rows.size();
                done[part]=(int)range.get("cursor_at");
                if((int)range.get("part")!=part || (int)range.get("stop_at")!=end ||
                        done[part]<(part==0?0:middle) || done[part]>end)
                    throw new IllegalStateException("Invalid partition bounds");
            }
            int count=db.query("SELECT * FROM outcome WHERE job=? ORDER BY line_no",rs->{
                int seen=0;
                while(rs.next()){
                    int line=rs.getInt("line_no");
                    if(line<1 || line>done[line<=middle?0:1])
                        throw new IllegalStateException("Unexpected outcome");
                    String raw=rows.get(line-1);
                    var expected=Schema.parse(format,raw);
                    if(!Objects.equals(expected.code(),rs.getString("code")) ||
                            !Objects.equals(expected.amount(),rs.getObject("amount")) ||
                            !Objects.equals(expected.reason(),rs.getString("reason")) ||
                            !Objects.equals(expected.reason()==null?null:raw,rs.getString("raw_line")))
                        throw new IllegalStateException("Outcome differs from input");
                    seen++;
                }
                return seen;
            },id);
            if(count!=done[0]+done[1]-middle)throw new IllegalStateException("Missing committed outcome");
        });
    }

    void partition(UUID id,int part,List<String> rows,Schema.Format format)throws Exception{
        var repo=new ResourcelessJobRepository();
        String name="range-"+part;
        var execution=repo.createJobExecution(name,new JobParameters());
        var stepExecution=repo.createStepExecution(name,execution);
        var step=new StepBuilder(name,repo).tasklet((c,ctx)->{
            long start=System.nanoTime();
            var range=db.queryForMap("SELECT * FROM segment WHERE job=? AND part=? FOR UPDATE",id,part);
            int from=(int)range.get("cursor_at"),limit=(int)range.get("stop_at"),end=Math.min(from+100,limit);
            if(from==limit)return RepeatStatus.FINISHED;
            int size=end-from;
            // One parameterized statement per chunk, independent of JDBC batch rewriting.
            String sql="INSERT INTO outcome(job,line_no,code,amount,reason,raw_line) VALUES "+
                String.join(",",Collections.nCopies(size,"(?,?,?,?,?,?)"));
            int written=db.update(sql,statement->{
                int column=1;
                for(int i=from;i<end;i++){
                    String line=rows.get(i);
                    var result=Schema.parse(format,line);
                    statement.setObject(column++,id);
                    statement.setInt(column++,i+1);
                    statement.setString(column++,result.code());
                    statement.setObject(column++,result.amount(),java.sql.Types.INTEGER);
                    statement.setString(column++,result.reason());
                    statement.setString(column++,result.reason()==null?null:line);
                }
            });
            if(written!=size)throw new IllegalStateException("Incomplete chunk");
            afterWrite(part,from);
            db.update("UPDATE segment SET cursor_at=? WHERE job=? AND part=?",end,id,part);
            recordTime(System.nanoTime()-start);
            return end==limit?RepeatStatus.FINISHED:RepeatStatus.CONTINUABLE;
        },manager).build();
        step.execute(stepExecution);
        if(stepExecution.getStatus()!=org.springframework.batch.core.BatchStatus.COMPLETED)
            throw new IllegalStateException("Partition failed "+part);
    }
    void afterWrite(int part,int offset){}
    void recordTime(long nanos){}
    void tick(){
        var jobs=db.queryForList("""
          SELECT id FROM imports WHERE state IN ('QUEUED','RUNNING') AND due<=now() ORDER BY due,id LIMIT 1
          """,UUID.class);
        for(var id:jobs)try{run(id);}catch(Exception problem){
            String reason=problem instanceof java.io.IOException?"Input unavailable or malformed":
                problem instanceof IllegalStateException?"Verify input digest and partition checkpoints":
                "Partition processing failed";
            db.update("UPDATE imports SET state='FAILED',failure=? WHERE id=? AND state<>'COMPLETE'",reason,id);
            if(problem instanceof InterruptedException)Thread.currentThread().interrupt();
        }
    }
    List<Map<String,Object>> report(){
        return db.queryForList("""
          SELECT i.id,i.fmt,i.total,i.state,i.due,i.failure,o.*,s.checkpoints,
            (i.state='COMPLETE' AND o.processed=i.total AND s.checkpoints=2
              AND o.processed=o.accepted+o.rejected) AS reconciled
          FROM (SELECT * FROM imports ORDER BY due DESC,id DESC LIMIT 40) i
          CROSS JOIN LATERAL (
            SELECT count(*) processed,count(amount) accepted,count(reason) rejected,
                   coalesce(sum(amount),0) units FROM outcome WHERE job=i.id
          ) o
          CROSS JOIN LATERAL (
            SELECT count(*) checkpoints FROM segment WHERE job=i.id AND cursor_at=stop_at
          ) s ORDER BY i.due DESC,i.id DESC
          """);
    }
}
