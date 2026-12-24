package dev.jarvis.server.chat;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;

/** Owner-authored drafts only. This endpoint cannot dispatch tools or create an approval. */
@RestController
@RequestMapping("/api/v1/devices/{device}/workflows")
class WorkflowController {
    private final JdbcClient jdbc;
    WorkflowController(JdbcClient jdbc){this.jdbc=jdbc;}

    record Spec(String name,String command,String trigger,String value,boolean enabled){}
    record Entry(UUID id,Spec spec){}

    private static ResponseStatusException invalid(){
        return new ResponseStatusException(HttpStatus.BAD_REQUEST,"Quy trình không hợp lệ.");
    }

    static Spec validate(Spec raw){
        if(raw==null||raw.trigger()==null||raw.command()==null||raw.command().length()>800)throw invalid();
        try{
            String name=MemoryRules.clean("NOTE",raw.name()).content();
            if(name.length()<2||name.length()>64)throw invalid();
            var lines=raw.command().strip().lines().toList();
            if(lines.isEmpty()||lines.size()>5)throw invalid();
            var clean=new ArrayList<String>();
            for(String line:lines)clean.add(MemoryRules.clean("NOTE",line).content());
            String value=Objects.toString(raw.value(),"").strip();
            switch(raw.trigger()){
                case "TIME" -> {if(!value.matches("(?:[01][0-9]|2[0-3]):[0-5][0-9]"))throw invalid();}
                case "APP" -> {
                    value=MemoryRules.clean("NOTE",value).content();
                    if(value.length()>64)throw invalid();
                }
                case "ONLINE","MANUAL" -> {if(!value.isEmpty())throw invalid();}
                default -> throw invalid();
            }
            return new Spec(name,String.join("\n",clean),raw.trigger(),value,raw.enabled());
        }catch(IllegalArgumentException unsafe){throw invalid();}
    }

    private UUID scope(Authentication auth,UUID device,boolean lock){
        UUID owner=UUID.fromString(auth.getName());
        jdbc.sql("SELECT id FROM devices WHERE owner_id=? AND id=? AND revoked_at IS NULL"+(lock?" FOR UPDATE":""))
            .params(owner,device).query(UUID.class).optional().orElseThrow(WorkflowController::missing);
        return owner;
    }
    private static ResponseStatusException missing(){return new ResponseStatusException(HttpStatus.NOT_FOUND);}

    @GetMapping List<Entry> list(Authentication auth,@PathVariable UUID device){
        var owner=scope(auth,device,false);
        return jdbc.sql("""
            SELECT w.* FROM owner_workflows w JOIN devices d ON w.device_id=d.id AND w.owner_id=d.owner_id
            WHERE w.owner_id=? AND w.device_id=? AND d.revoked_at IS NULL ORDER BY w.updated_at DESC LIMIT 30
            """).params(owner,device).query((r,i)->new Entry(r.getObject("id",UUID.class),
            new Spec(r.getString("name"),r.getString("command"),r.getString("trigger_kind"),r.getString("trigger_value"),r.getBoolean("enabled")))).list();
    }

    @PostMapping @Transactional
    public Entry create(Authentication auth,@PathVariable UUID device,@RequestBody Spec raw){
        var owner=scope(auth,device,true);
        var spec=validate(raw);
        UUID id=UUID.randomUUID();
        int n=jdbc.sql("""
            INSERT INTO owner_workflows(id,owner_id,device_id,name,command,trigger_kind,trigger_value,enabled)
            SELECT ?,?,?,?,?,?,?,? WHERE (SELECT count(*) FROM owner_workflows WHERE owner_id=? AND device_id=?)<30
            ON CONFLICT DO NOTHING
            """).params(id,owner,device,spec.name(),spec.command(),spec.trigger(),spec.value(),spec.enabled(),owner,device).update();
        if(n!=1)throw new ResponseStatusException(HttpStatus.CONFLICT);
        return new Entry(id,spec);
    }

    @PutMapping("/{id}") @Transactional
    public Entry edit(Authentication auth,@PathVariable UUID device,@PathVariable UUID id,@RequestBody Spec raw){
        var owner=scope(auth,device,true);
        var spec=validate(raw);
        try{
            int n=jdbc.sql("""
                UPDATE owner_workflows SET name=?,command=?,trigger_kind=?,trigger_value=?,enabled=?,updated_at=now()
                WHERE owner_id=? AND device_id=? AND id=?
                """).params(spec.name(),spec.command(),spec.trigger(),spec.value(),spec.enabled(),owner,device,id).update();
            if(n!=1)throw missing();
        }catch(org.springframework.dao.DuplicateKeyException duplicate){throw new ResponseStatusException(HttpStatus.CONFLICT);}
        return new Entry(id,spec);
    }

    @DeleteMapping("/{id}") @Transactional
    public void remove(Authentication auth,@PathVariable UUID device,@PathVariable UUID id){
        if(jdbc.sql("DELETE FROM owner_workflows WHERE owner_id=? AND device_id=? AND id=?")
            .params(scope(auth,device,true),device,id).update()!=1)throw missing();
    }
}
