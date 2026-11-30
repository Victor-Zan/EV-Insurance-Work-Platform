package com.evinsurance.platform.integration.map;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.evinsurance.platform.identity.domain.*;
import com.evinsurance.platform.organization.infrastructure.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

class MapLocationServiceTest {
    private final RegionMapper regions=mock(RegionMapper.class);
    private final MapProvider provider=mock(MapProvider.class);
    private final MapLocationService service=new MapLocationService(provider,regions,mock(com.evinsurance.platform.audit.application.AuditService.class));
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    private void role(Role role){var user=new CurrentUser(1,"synthetic","合成客服",Set.of(role),null,0);SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user,null,List.of()));}
    private RegionEntity region(long id,Long parent,int level,String code,String name){var r=new RegionEntity();r.setId(id);r.setParentId(parent);r.setLevel(level);r.setCode(code);r.setName(name);r.setEnabled(true);return r;}
    @Test void staffCanUseMapLocationApisAndOtherRolesCannot(){
        for(var r:List.of(Role.REPAIR_SHOP,Role.OWNER)){role(r);assertThatThrownBy(service::configuration).isInstanceOf(com.evinsurance.platform.foundation.api.ApiException.class).extracting("code").isEqualTo("FORBIDDEN");assertThatThrownBy(()->service.resolve(3,"合成街道10号")).extracting("code").isEqualTo("FORBIDDEN");assertThatThrownBy(()->service.regions(null,1,20)).extracting("code").isEqualTo("FORBIDDEN");}
        verifyNoInteractions(provider,regions);when(provider.providerId()).thenReturn("AMAP_WEB_V1");for(var allowed:List.of(Role.ADMIN,Role.CUSTOMER_SERVICE)){role(allowed);assertThat(service.configuration().recommendationsAvailable()).isTrue();assertThat(service.configuration().mock()).isFalse();}
    }
    @Test void hierarchyIsVerifiedBeforeAnyExternalLookup(){
        role(Role.CUSTOMER_SERVICE);var province=region(1,null,1,"440000","广东省");var city=region(2,1L,2,"440100","广州市");var district=region(3,2L,3,"440106","天河区");
        when(regions.selectById(3L)).thenReturn(district);when(regions.selectById(2L)).thenReturn(city);when(regions.selectOne(any())).thenReturn(province);
        when(provider.resolve(any())).thenReturn(List.of());service.resolve(3,"合成街道10号");
        verify(provider).resolve(new MapProvider.Address("广州市","440100","天河区","440106","合成街道10号"));
        reset(provider);city.setParentId(99L);assertThatThrownBy(()->service.resolve(3,"合成街道10号")).hasMessageContaining("广东城市");verifyNoInteractions(provider);
        city.setParentId(1L);district.setEnabled(false);assertThatThrownBy(()->service.resolve(3,"合成街道10号")).hasMessageContaining("广东区县");verifyNoInteractions(provider);
    }
    @Test void pageLimitAndNoConfiguredGuangdongNeverCreateCityCentreFallback(){
        role(Role.CUSTOMER_SERVICE);assertThatThrownBy(()->service.regions(null,1,101)).isInstanceOf(com.evinsurance.platform.foundation.api.ApiException.class);
        assertThat(service.regions(null,1,20).records()).isEmpty();verifyNoInteractions(provider);
    }
    @Test void shenzhenUniversityProperNameDoesNotMaskForeignAdministrativeAddresses(){
        for(String detail:List.of("龙翔大道2001号香港中文大学（深圳）东门","龙翔大道2001号香港中文大学(深圳)东门"))
            assertThatCode(()->GuangdongAddress.validate(new MapProvider.Address("深圳市","440300","龙岗区","440307",detail))).doesNotThrowAnyException();
        for(String detail:List.of("香港沙田马料水大学道1号","香港中文大学（深圳）旁香港特别行政区","福建省香港中文大学（深圳）"))
            assertThatThrownBy(()->GuangdongAddress.validate(new MapProvider.Address("深圳市","440300","龙岗区","440307",detail))).hasMessageContaining("省外");
    }

    @Test void pointSelectionRequiresRoleHierarchyAndMatchingGuangdongAdministrationBeforeConfirmation(){
        role(Role.OWNER);assertThatThrownBy(()->service.selectedPoint(3,new MapProvider.Point(23,113))).extracting("code").isEqualTo("FORBIDDEN");verifyNoInteractions(provider);
        role(Role.CUSTOMER_SERVICE);var province=region(1,null,1,"440000","广东省");var city=region(2,1L,2,"440100","广州市");var district=region(3,2L,3,"440106","天河区");when(regions.selectById(3L)).thenReturn(district);when(regions.selectById(2L)).thenReturn(city);when(regions.selectOne(any())).thenReturn(province);when(provider.providerId()).thenReturn("AMAP_WEB_V1");var point=new MapProvider.Point(23,113);
        when(provider.locate(point)).thenReturn(new MapProvider.AddressCandidate("合成地图选点",point,"广东省","广州市","天河区","440106","REVERSE","REQUIRES_CONFIRMATION",false));var choice=service.selectedPoint(3,point).getFirst();assertThat(choice.candidate().status()).isEqualTo("REQUIRES_CONFIRMATION");assertThat(service.session(choice.token(),false).confirmed()).isFalse();verify(provider,times(1)).locate(point);
        when(provider.locate(point)).thenReturn(new MapProvider.AddressCandidate("同名外省",point,"湖南省","广州市","天河区","430106","REVERSE","REQUIRES_CONFIRMATION",false));var foreign=service.selectedPoint(3,point).getFirst();assertThat(foreign.candidate().status()).isEqualTo("REGION_MISMATCH");assertThatThrownBy(()->service.confirm(foreign.token())).isInstanceOf(com.evinsurance.platform.foundation.api.ApiException.class);
    }
    private MapProvider.AddressCandidate candidate(){return new MapProvider.AddressCandidate("合成街道10号",new MapProvider.Point(23,113),"广东省","广州市","天河区","440106","兴趣点","REQUIRES_CONFIRMATION",false);}
    private void searchSetup(){
        role(Role.CUSTOMER_SERVICE);
        when(regions.selectById(3L)).thenReturn(region(3,2L,3,"440106","天河区"));
        when(regions.selectById(2L)).thenReturn(region(2,1L,2,"440100","广州市"));
        when(regions.selectOne(any())).thenReturn(region(1,null,1,"440000","广东省"));
        when(provider.providerId()).thenReturn("AMAP_WEB_V1");
        when(provider.places(any(),anyInt())).thenReturn(new MapProvider.PlacePage(1,10,false,Collections.nCopies(10,candidate())));
    }
    @Test void repeatedSearchesContinueBeyondFortyCandidatesWithoutWaitingOrAutomaticRetries(){
        searchSetup();UUID last=null;
        for(int i=0;i<12;i++){var choices=service.places(3,"合成街道10号",1);assertThat(choices.records()).hasSize(10);last=choices.records().getLast().token();}
        assertThat(service.session(last,false).confirmed()).isFalse();
        verify(provider,times(12)).places(any(),eq(1));
        assertThatThrownBy(()->service.places(3,"合成街道10号",21)).isInstanceOf(com.evinsurance.platform.foundation.api.ApiException.class);
        verify(provider,times(12)).places(any(),anyInt());
    }
    @Test void cachePressureEvictsOldUnconfirmedCandidatesAndRetainsConfirmedLocations(){
        searchSetup();var confirmed=service.remember(3,List.of(candidate())).getFirst();service.confirm(confirmed.token());
        var oldest=service.remember(3,List.of(candidate())).getFirst();
        for(int i=0;i<110;i++)assertThat(service.places(3,"合成街道10号",1).records()).hasSize(10);
        assertThat(service.session(confirmed.token(),true).confirmed()).isTrue();
        assertThatThrownBy(()->service.session(oldest.token(),false)).extracting("code").isEqualTo("NOT_FOUND");
        assertThat((Map<?,?>)org.springframework.test.util.ReflectionTestUtils.getField(service,"sessions")).hasSize(1000);
        verify(provider,times(110)).places(any(),eq(1));
    }
    @Test void fullConfirmedCacheStillAcceptsNewSearchAndNeverReturnsAlreadyEvictedNewCandidates(){
        searchSetup();UUID oldest=null;
        for(int i=0;i<1000;i++){var choice=service.remember(3,List.of(candidate())).getFirst();if(i==0)oldest=choice.token();service.confirm(choice.token());}
        var latest=service.places(3,"合成街道10号",1);
        for(var choice:latest.records())assertThat(service.session(choice.token(),false).confirmed()).isFalse();
        UUID evicted=oldest;assertThatThrownBy(()->service.session(evicted,false)).extracting("code").isEqualTo("NOT_FOUND");
        assertThat((Map<?,?>)org.springframework.test.util.ReflectionTestUtils.getField(service,"sessions")).hasSize(1000);
    }
    @Test void expiryAndActorIsolationRemainEnforcedWithoutAnAccountCandidateQuota(){
        searchSetup();var choice=service.remember(3,List.of(candidate())).getFirst();var saved=service.session(choice.token(),false);
        var other=new CurrentUser(2,"synthetic-other","合成另一客服",Set.of(Role.CUSTOMER_SERVICE),null,0);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(other,null,List.of()));
        assertThatThrownBy(()->service.session(choice.token(),false)).extracting("code").isEqualTo("NOT_FOUND");
        role(Role.CUSTOMER_SERVICE);
        @SuppressWarnings("unchecked") var cache=(Map<UUID,MapLocationService.Session>)org.springframework.test.util.ReflectionTestUtils.getField(service,"sessions");
        cache.put(saved.token(),new MapLocationService.Session(saved.token(),saved.actorId(),saved.districtId(),saved.candidate(),saved.confirmed(),java.time.Instant.now().minusSeconds(1),saved.provider()));
        assertThatThrownBy(()->service.confirm(saved.token())).extracting("code").isEqualTo("MAP_LOCATION_EXPIRED");
        service.places(3,"合成街道10号",1);assertThat(cache).doesNotContainKey(saved.token());
    }
}
