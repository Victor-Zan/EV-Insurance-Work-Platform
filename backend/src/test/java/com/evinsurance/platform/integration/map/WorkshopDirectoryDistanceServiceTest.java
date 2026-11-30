package com.evinsurance.platform.integration.map;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.evinsurance.platform.foundation.api.ApiException;
import com.evinsurance.platform.identity.domain.*;
import com.evinsurance.platform.workorder.api.WorkOrderViews;
import com.evinsurance.platform.workorder.application.WorkOrderService;
import java.util.*;
import org.junit.jupiter.api.*;

class WorkshopDirectoryDistanceServiceTest {
    final UUID caseId=UUID.randomUUID(),planId=UUID.randomUUID();
    final MapProvider.Point origin=new MapProvider.Point(22.5,114.1);
    final WorkshopDirectoryService access=mock(WorkshopDirectoryService.class);
    final WorkshopDirectoryMapper directory=mock(WorkshopDirectoryMapper.class);
    final AutomaticDispatchService automatic=mock(AutomaticDispatchService.class);
    final MapLocationService locations=mock(MapLocationService.class);
    final MapProvider provider=mock(MapProvider.class);
    final WorkOrderService orders=mock(WorkOrderService.class);
    final WorkOrderViews.WorkOrder order=mock(WorkOrderViews.WorkOrder.class);
    final WorkshopDirectoryDistanceService service=new WorkshopDirectoryDistanceService(access,directory,automatic,locations,provider,orders){@Override void pace(){}};
    List<WorkshopDirectoryService.Entry> entries;
    @BeforeEach void setup(){
        when(access.access(caseId)).thenReturn(new CurrentUser(9,"synthetic","Synthetic",Set.of(Role.CUSTOMER_SERVICE),null,0));
        when(automatic.directoryContext(eq(caseId),any())).thenReturn(new AutomaticDispatchService.DirectoryContext(1,3,3,new MapProvider.AddressCandidate("合成接车点",origin,"广东省","深圳市","福田区","440304","门牌号","REQUIRES_CONFIRMATION",false),null,false));
        when(orders.get(caseId)).thenReturn(order);when(order.version()).thenReturn(1L);
        when(directory.revision()).thenReturn("revision-1");
        entries=java.util.stream.IntStream.rangeClosed(1,31).mapToObj(i->new WorkshopDirectoryService.Entry(i,"合成门店"+i,"广东省深圳市福田区合成路"+i+"号",null,3,"福田区")).toList();
        when(directory.count("",null)).thenAnswer(inv->(long)entries.size());
        when(directory.rows(eq(""),isNull(),anyInt(),eq(100))).thenAnswer(inv->entries.stream().skip((int)inv.getArgument(2)).limit(100).toList());
        when(locations.address(eq(3L),anyString())).thenReturn(new MapProvider.Address("深圳市","440300","福田区","440304","合成路"));
        when(provider.resolve(any())).thenAnswer(inv->{var a=(MapProvider.Address)inv.getArgument(0);int i=Integer.parseInt(a.detail().replaceAll("\\D",""));return List.of(new MapProvider.AddressCandidate(a.detail(),new MapProvider.Point(22.6,114+i/1000.0),"广东省","深圳市","福田区","440304","门牌号","REQUIRES_CONFIRMATION",false));});
        when(provider.driving(any(),any(),eq(32))).thenAnswer(inv->{assertThat((MapProvider.Point)inv.getArgument(0)).isEqualTo(origin);var to=(MapProvider.Point)inv.getArgument(1);int i=(int)Math.round((to.longitude()-114)*1000);return new MapProvider.DrivingRoute(i==31?500:i==2||i==3?1000:10000+i,60L,32,0,false);});
    }
    @Test void allCandidatesAreComparedBeforePagingWithStableTiesAndReadOnlySearch(){
        var result=service.start(caseId,planId);verifyNoInteractions(provider);
        result=service.advance(caseId,result.queryId(),0,false,"",1,20);assertThat(result.processed()).isEqualTo(10);assertThat(result.status()).isEqualTo("RUNNING");
        verify(provider,times(10)).driving(any(),any(),eq(32));
        var replay=service.advance(caseId,result.queryId(),0,false,"",1,20);assertThat(replay.processed()).isEqualTo(10);verify(provider,times(10)).driving(any(),any(),eq(32));
        while(result.status().equals("RUNNING"))result=service.advance(caseId,result.queryId(),result.processed(),false,"",1,20);
        assertThat(result.status()).isEqualTo("READY");assertThat(result.shops().records()).extracting(WorkshopDirectoryDistanceService.Row::id).startsWith(31L,2L,3L);
        assertThat(service.read(caseId,result.queryId(),"合成门店31",1,20).shops().records()).extracting(WorkshopDirectoryDistanceService.Row::id).containsExactly(31L);
        assertThat(service.read(caseId,result.queryId(),"",2,20).shops().records()).hasSize(11);
        assertThat(service.start(caseId,UUID.randomUUID()).queryId()).isEqualTo(result.queryId());
        verify(provider,times(31)).resolve(any());verify(provider,times(31)).driving(any(),any(),eq(32));
    }
    @Test void ambiguousMockAndFailedRoutesRemainUnknownAtTheEnd(){
        entries=entries.subList(0,4);
        doReturn(List.of(new MapProvider.AddressCandidate("模拟位置",new MapProvider.Point(22.6,114.003),"广东省","深圳市","福田区","440304","门牌号","REQUIRES_CONFIRMATION",true))).when(provider).resolve(argThat(a->a!=null&&a.detail().endsWith("3号")));
        doReturn(List.of()).when(provider).resolve(argThat(a->a!=null&&a.detail().endsWith("1号")));
        doThrow(MapFailure.of("NO_ROUTE")).when(provider).driving(any(),argThat(p->p!=null&&Math.abs(p.longitude()-114.002)<.000001),eq(32));
        var start=service.start(caseId,planId);var done=service.advance(caseId,start.queryId(),0,false,"",1,20);
        assertThat(done.status()).isEqualTo("PARTIAL");assertThat(done.shops().records()).extracting(WorkshopDirectoryDistanceService.Row::id).containsExactly(4L,1L,2L,3L);
        assertThat(done.shops().records().get(1).metres()).isNull();assertThat(done.shops().records().get(2).distanceStatus()).isEqualTo("MAP_NO_ROUTE");
    }
    @Test void supplierBlockNeverAutomaticallyRetriesAndResumeIsExplicit(){
        entries=entries.subList(0,1);when(provider.driving(any(),any(),eq(32))).thenThrow(MapFailure.of("QUOTA")).thenReturn(new MapProvider.DrivingRoute(1234,50L,32,0,false));
        var start=service.start(caseId,planId);var blocked=service.advance(caseId,start.queryId(),0,false,"",1,20);
        assertThat(blocked.status()).isEqualTo("BLOCKED");assertThat(blocked.processed()).isZero();assertThat(blocked.message()).contains("额度");
        service.advance(caseId,start.queryId(),0,false,"",1,20);verify(provider,times(1)).driving(any(),any(),eq(32));
        var done=service.advance(caseId,start.queryId(),0,true,"",1,20);assertThat(done.status()).isEqualTo("READY");assertThat(done.shops().records().getFirst().metres()).isEqualTo(1234);
        verify(provider,times(1)).resolve(any());
    }
    @Test void movingPickupInvalidatesTheOldQueryButReusesUnchangedShopCoordinates(){
        entries=entries.subList(0,1);var first=service.start(caseId,planId);service.advance(caseId,first.queryId(),0,false,"",1,20);
        var moved=new MapProvider.Point(22.7,114.3);
        when(automatic.directoryContext(eq(caseId),any())).thenReturn(new AutomaticDispatchService.DirectoryContext(1,3,3,new MapProvider.AddressCandidate("新接车点",moved,"广东省","深圳市","福田区","440304","门牌号","REQUIRES_CONFIRMATION",false),null,false));
        when(provider.driving(eq(moved),any(),eq(32))).thenReturn(new MapProvider.DrivingRoute(2345,80L,32,0,false));
        var next=service.start(caseId,UUID.randomUUID());assertThat(next.queryId()).isNotEqualTo(first.queryId());
        assertThatThrownBy(()->service.read(caseId,first.queryId(),"",1,20)).isInstanceOf(ApiException.class);
        assertThat(service.advance(caseId,next.queryId(),0,false,"",1,20).shops().records().getFirst().metres()).isEqualTo(2345);
        verify(provider,times(1)).resolve(any());
    }
    @Test void ownershipCaseVersionAndSourceRevisionAreCheckedBeforeMoreExternalCalls(){
        var first=service.start(caseId,planId);
        when(access.access(caseId)).thenReturn(new CurrentUser(10,"other","Other",Set.of(Role.CUSTOMER_SERVICE),null,0));
        assertThatThrownBy(()->service.read(caseId,first.queryId(),"",1,20)).isInstanceOf(ApiException.class);
        when(access.access(caseId)).thenReturn(new CurrentUser(9,"synthetic","Synthetic",Set.of(Role.CUSTOMER_SERVICE),null,0));when(order.version()).thenReturn(2L);
        assertThatThrownBy(()->service.advance(caseId,first.queryId(),0,false,"",1,20)).isInstanceOf(ApiException.class);
        verifyNoInteractions(provider);
        when(order.version()).thenReturn(1L);var next=service.start(caseId,planId);when(directory.revision()).thenReturn("changed");
        assertThatThrownBy(()->service.read(caseId,next.queryId(),"",1,20)).isInstanceOf(ApiException.class);
        verifyNoInteractions(provider);
    }

    @Test void aNewPickupCancelsTheOldBatchBeforeItsNextProviderCallAndReturnsWithoutWaiting()throws Exception{
        var entered=new java.util.concurrent.CountDownLatch(1);var release=new java.util.concurrent.CountDownLatch(1);
        var moved=new MapProvider.Point(22.8,114.4);
        doAnswer(inv->{var from=(MapProvider.Point)inv.getArgument(0);if(from.equals(origin)){entered.countDown();if(!release.await(5,java.util.concurrent.TimeUnit.SECONDS))throw new IllegalStateException("Synthetic route gate expired");}return new MapProvider.DrivingRoute(from.equals(origin)?9000:600,30L,32,0,false);}).when(provider).driving(any(),any(),eq(32));
        var first=service.start(caseId,planId);var pending=java.util.concurrent.CompletableFuture.supplyAsync(()->service.advance(caseId,first.queryId(),0,false,"",1,20));
        try{
            assertThat(entered.await(5,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            Assertions.assertTimeoutPreemptively(java.time.Duration.ofSeconds(1),()->assertThat(service.read(caseId,first.queryId(),"",1,20).processed()).isZero());
            when(automatic.directoryContext(eq(caseId),any())).thenReturn(new AutomaticDispatchService.DirectoryContext(1,3,3,new MapProvider.AddressCandidate("新合成接车地点",moved,"广东省","深圳市","福田区","440304","门牌号","REQUIRES_CONFIRMATION",false),null,false));
            var next=Assertions.assertTimeoutPreemptively(java.time.Duration.ofSeconds(1),()->service.start(caseId,UUID.randomUUID()));
            assertThat(next.pickupAddress()).isEqualTo("新合成接车地点");assertThat(next.processed()).isZero();assertThat(next.shops().records()).allMatch(row->row.metres()==null);
            release.countDown();assertThatThrownBy(()->pending.get(3,java.util.concurrent.TimeUnit.SECONDS)).hasRootCauseInstanceOf(ApiException.class);
            verify(provider,times(1)).resolve(any());verify(provider,times(1)).driving(eq(origin),any(),eq(32));
            var updated=service.advance(caseId,next.queryId(),0,false,"",1,20);assertThat(updated.processed()).isEqualTo(1);assertThat(updated.total()).isEqualTo(31);
            assertThat(updated.shops().records().getFirst().metres()).isEqualTo(600);verify(provider,times(1)).resolve(any());verify(provider,times(1)).driving(eq(moved),any(),eq(32));
        }finally{release.countDown();}
    }
}
