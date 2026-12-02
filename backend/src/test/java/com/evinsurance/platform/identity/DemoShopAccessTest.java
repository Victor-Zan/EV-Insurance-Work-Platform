package com.evinsurance.platform.identity;

import static org.assertj.core.api.Assertions.assertThat;
import com.evinsurance.platform.identity.domain.*;
import com.evinsurance.platform.identity.infrastructure.DemoShopAccess;
import java.util.Set;
import org.junit.jupiter.api.Test;

class DemoShopAccessTest {
    private CurrentUser actor(long id,String name,Set<Role> roles,Long shop){return new CurrentUser(id,name,"Synthetic demo",roles,shop,3);}
    @Test void optInRequiresExactIdentityAndOnlyShopRole(){
        var access=new DemoShopAccess(42,"demo");
        assertThat(access.identify(actor(42,"demo",Set.of(Role.REPAIR_SHOP),1L)).allShopsDemo()).isTrue();
        assertThat(access.identify(actor(43,"demo",Set.of(Role.REPAIR_SHOP),1L)).allShopsDemo()).isFalse();
        assertThat(access.identify(actor(42,"other",Set.of(Role.REPAIR_SHOP),1L)).allShopsDemo()).isFalse();
        assertThat(access.identify(actor(42,"demo",Set.of(Role.ADMIN),1L)).allShopsDemo()).isFalse();
        assertThat(access.identify(actor(42,"demo",Set.of(Role.REPAIR_SHOP,Role.OWNER),1L)).allShopsDemo()).isFalse();
        assertThat(access.identify(actor(42,"demo",Set.of(Role.REPAIR_SHOP),null)).allShopsDemo()).isFalse();
        assertThat(new DemoShopAccess(0,"").identify(actor(42,"demo",Set.of(Role.REPAIR_SHOP),1L)).allShopsDemo()).isFalse();
    }
}
