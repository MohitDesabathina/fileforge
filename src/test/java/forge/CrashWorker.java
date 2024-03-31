package forge;
import java.nio.file.*;
import java.util.*;

public class CrashWorker {
    public static void main(String[] args)throws Exception{
        var ds=new org.postgresql.ds.PGSimpleDataSource();
        ds.setServerNames(new String[]{"127.0.0.1"});
        ds.setPortNumbers(new int[]{Integer.parseInt(args[0])});
        ds.setDatabaseName("postgres");ds.setUser("postgres");
        var worker=new Forge(ds,Path.of(args[1])){
            @Override void afterWrite(int part,int offset){
                if(part==0&&offset==100&&args[3].equals("interrupt"))Runtime.getRuntime().halt(74);
            }
        };
        worker.run(UUID.fromString(args[2]));
    }
}
