package com.evinsurance.platform.integration.map;

import com.evinsurance.platform.foundation.api.*;
import com.evinsurance.platform.workorder.application.WorkOrderService;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.concurrent.locks.ReentrantLock;
import org.springframework.stereotype.Service;

/** Client-driven bounded batches; no provider calls on reads, search or pagination. */
@Service
public class WorkshopDirectoryDistanceService {
    public record Row(long id,String name,String address,String contactPhone,long districtId,String district,Long metres,Long seconds,String distanceStatus){}
    public record Result(UUID queryId,String status,int processed,int total,String message,String pickupAddress,Instant expiresAt,PageResponse<Row> shops){}
    private record Owner(long actor,UUID caseId){}
    private record Position(MapProvider.Point point,Instant expires){}
    private static final Set<String> STOP=Set.of("MAP_CREDENTIALS","MAP_PERMISSION","MAP_QUOTA","MAP_LOCAL_BUDGET","MAP_RATE_LIMIT");
    private static final class Comparison {
        final UUID id=UUID.randomUUID();final Owner owner;final long version;final String revision;final MapProvider.Point origin;
        final Instant expires=Instant.now().plusSeconds(7200);final List<Row> rows;final int warmCount;
        volatile int processed;volatile String blocked="";volatile String pickupAddress;
        Comparison(Owner owner,long version,String revision,MapProvider.Point origin,String pickupAddress,List<WorkshopDirectoryService.Entry> entries,int warmCount){
            this.owner=owner;this.version=version;this.revision=revision;this.origin=origin;this.pickupAddress=pickupAddress;this.warmCount=warmCount;
            rows=new ArrayList<>(entries.stream().map(e->row(e,null,null,"PENDING")).toList());
        }
    }
    private final WorkshopDirectoryService access;private final WorkshopDirectoryMapper directory;private final AutomaticDispatchService automatic;
    private final MapLocationService locations;private final MapProvider provider;private final WorkOrderService orders;
    private final Map<UUID,Comparison> comparisons=new ConcurrentHashMap<>();private final Map<Owner,UUID> active=new ConcurrentHashMap<>();
    private final Map<String,Position> positions=new ConcurrentHashMap<>();private final ReentrantLock advancing=new ReentrantLock();
    private long lastCall;
    public WorkshopDirectoryDistanceService(WorkshopDirectoryService access,WorkshopDirectoryMapper directory,AutomaticDispatchService automatic,MapLocationService locations,MapProvider provider,WorkOrderService orders){
        this.access=access;this.directory=directory;this.automatic=automatic;this.locations=locations;this.provider=provider;this.orders=orders;
    }
    @org.springframework.scheduling.annotation.Scheduled(fixedDelay=60000)
    public void purge(){
        comparisons.values().removeIf(c->!c.expires.isAfter(Instant.now()));
        active.entrySet().removeIf(e->!comparisons.containsKey(e.getValue()));
        positions.values().removeIf(p->!p.expires().isAfter(Instant.now()));
    }
    public synchronized Result start(UUID caseId,UUID planId){
        var actor=access.access(caseId);var context=automatic.directoryContext(caseId,planId);purge();
        var owner=new Owner(actor.id(),caseId);String revision=directory.revision();
        UUID currentId=active.get(owner);var current=currentId==null?null:comparisons.get(currentId);
        if(current!=null&&current.version==context.version()&&current.revision.equals(revision)&&current.origin.equals(context.location().point())){current.pickupAddress=context.location().address();return result(current,"",1,20);}
        if(current==null&&comparisons.size()>=32)throw ApiException.conflict("DIRECTORY_DISTANCE_BUSY","测距轮次较多，请稍后再试");
        long total=directory.count("",null);if(total>10000)throw ApiException.conflict("DIRECTORY_DISTANCE_CAPACITY","候选超过本次全量比较容量，请联系管理员扩容；未截断候选");
        var entries=new ArrayList<WorkshopDirectoryService.Entry>();
        for(int offset=0;offset<total;offset+=100)entries.addAll(directory.rows("",null,offset,100));
        if(entries.size()!=total||entries.stream().map(WorkshopDirectoryService.Entry::id).distinct().count()!=total||!revision.equals(directory.revision()))throw changed();
        // Previously located shops are remeasured first; no old-origin distance is reused.
        var warm=entries.stream().filter(e->{var cached=positions.get(positionKey(e.id(),e.districtId(),e.address()));return cached!=null&&cached.expires().isAfter(Instant.now());}).toList();
        var warmIds=new HashSet<>(warm.stream().map(WorkshopDirectoryService.Entry::id).toList());
        var ordered=new ArrayList<>(warm);entries.stream().filter(e->!warmIds.contains(e.id())).forEach(ordered::add);
        var comparison=new Comparison(owner,context.version(),revision,context.location().point(),context.location().address(),ordered,warm.size());
        comparisons.put(comparison.id,comparison);UUID previous=active.put(owner,comparison.id);if(previous!=null)comparisons.remove(previous);
        return result(comparison,"",1,20);
    }
    private Comparison own(UUID caseId,UUID id){
        var actor=access.access(caseId);var c=comparisons.get(id);
        if(c==null||!c.owner.equals(new Owner(actor.id(),caseId)))throw ApiException.missing("Directory distance query");
        if(!c.expires.isAfter(Instant.now()))throw ApiException.conflict("DIRECTORY_DISTANCE_EXPIRED","测距结果已过期，请重新定位接车地点");
        if(!id.equals(active.get(c.owner))||orders.get(caseId).version()!=c.version||!c.revision.equals(directory.revision())){comparisons.remove(id);throw changed();}
        return c;
    }
    public Result read(UUID caseId,UUID id,String query,int page,int size){return result(own(caseId,id),query,page,size);}
    public Result advance(UUID caseId,UUID id,int expectedProcessed,boolean resume,String query,int page,int size){
        PageResponse.offset(page,size);term(query);var c=own(caseId,id);
        if(!advancing.tryLock())return result(c,query,page,size);
        try{
            if(c.processed!=expectedProcessed||c.processed==c.rows.size()||!resume&&!c.blocked.isEmpty())return result(c,query,page,size);
            c.blocked="";long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(40);int end=Math.min(c.processed+10,c.rows.size());if(c.processed==0&&c.warmCount>0)end=Math.min(end,c.warmCount);
            var regions=new HashMap<Long,MapProvider.Address>();
            while(c.processed<end&&System.nanoTime()<deadline){
                requireActive(c);Row old;synchronized(c){old=c.rows.get(c.processed);}Long metres=null,seconds=null;String status="READY";
                try{
                    String key=positionKey(old.id(),old.districtId(),old.address());var cached=positions.get(key);MapProvider.Point target;
                    if(cached!=null&&cached.expires().isAfter(Instant.now()))target=cached.point();
                    else{
                        var region=regions.computeIfAbsent(old.districtId(),d->locations.address(d,"网点地址核验"));
                        var address=new MapProvider.Address(region.city(),region.cityAdcode(),region.district(),region.districtAdcode(),old.address());
                        pace();requireActive(c);var candidates=provider.resolve(address).stream().distinct().toList();
                        if(candidates.size()!=1)throw MapFailure.of("AMBIGUOUS");var candidate=candidates.getFirst();
                        if(candidate.mock()||!"REQUIRES_CONFIRMATION".equals(candidate.status())||!"REQUIRES_CONFIRMATION".equals(GuangdongAddress.status(address,candidate)))throw MapFailure.of("REGION_MISMATCH");
                        target=candidate.point();GuangdongAddress.point(target);
                        if(positions.size()>=10000)purge();if(positions.size()<10000)positions.put(key,new Position(target,Instant.now().plusSeconds(7200)));
                    }
                    pace();requireActive(c);var route=provider.driving(c.origin,target,32);
                    if(route.mock()||route.metres()<0)throw MapFailure.of("BAD_RESPONSE");metres=route.metres();seconds=route.seconds();
                }catch(MapFailure failure){status=failure.code();if(STOP.contains(status)){c.blocked=failure.getMessage();break;}}
                catch(ApiException failure){if("DIRECTORY_DISTANCE_CHANGED".equals(failure.code()))throw failure;status=failure.code();}
                synchronized(c){c.rows.set(c.processed,new Row(old.id(),old.name(),old.address(),old.contactPhone(),old.districtId(),old.district(),metres,seconds,status));c.processed++;}
            }
            own(caseId,id);return result(c,query,page,size);
        }finally{advancing.unlock();}
    }
    private static String positionKey(long id,long district,String address){return id+":"+district+":"+address;}
    private void requireActive(Comparison c){if(!c.id.equals(active.get(c.owner)))throw changed();}
    // Shared across directory comparisons; no waits inside a database transaction.
    void pace(){long pause=TimeUnit.MILLISECONDS.toNanos(600)-(System.nanoTime()-lastCall);if(pause>0)LockSupport.parkNanos(pause);if(Thread.currentThread().isInterrupted())throw MapFailure.of("TIMEOUT");lastCall=System.nanoTime();}
    private static String term(String value){String term=Objects.toString(value,"").trim().toLowerCase(Locale.ROOT);if(term.length()>100)throw ApiException.invalid("网点搜索最多100字");return term;}
    private Result result(Comparison c,String query,int page,int size){
        int offset=PageResponse.offset(page,size);String term=term(query);
        synchronized(c){
            var sorted=c.rows.stream().filter(r->term.isEmpty()||(r.name()+" "+r.address()+" "+Objects.toString(r.contactPhone(),"")).toLowerCase(Locale.ROOT).contains(term))
                .sorted(Comparator.comparing(Row::metres,Comparator.nullsLast(Long::compareTo)).thenComparingLong(Row::id)).toList();
            boolean done=c.processed==c.rows.size();String status=!c.blocked.isEmpty()?"BLOCKED":!done?"RUNNING":c.rows.stream().allMatch(r->r.metres()!=null)?"READY":"PARTIAL";
            return new Result(c.id,status,c.processed,c.rows.size(),c.blocked,c.pickupAddress,c.expires,new PageResponse<>(page,size,sorted.size(),sorted.stream().skip(offset).limit(size).toList()));
        }
    }
    private static Row row(WorkshopDirectoryService.Entry e,Long metres,Long seconds,String status){return new Row(e.id(),e.name(),e.address(),e.contactPhone(),e.districtId(),e.district(),metres,seconds,status);}
    private static ApiException changed(){return ApiException.conflict("DIRECTORY_DISTANCE_CHANGED","案件、接车地点或网点资料已变化，请重新开始测距");}
}
