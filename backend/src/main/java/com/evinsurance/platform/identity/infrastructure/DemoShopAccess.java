package com.evinsurance.platform.identity.infrastructure;

import com.evinsurance.platform.identity.domain.CurrentUser;
import com.evinsurance.platform.identity.domain.Role;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Explicit, server-controlled exception for one demonstration account. Disabled by default. */
@Component
public class DemoShopAccess {
    private final long userId;
    private final String username;
    public DemoShopAccess(@Value("${DEMO_REPAIR_SHOP_USER_ID:0}") long userId,
                          @Value("${DEMO_REPAIR_SHOP_USERNAME:}") String username) {
        this.userId=userId;this.username=username;
    }
    public CurrentUser identify(CurrentUser user) {
        boolean allowed=userId>0 && user.id()==userId && !username.isBlank() && username.equals(user.username())
            && user.roles().equals(java.util.Set.of(Role.REPAIR_SHOP)) && user.shopId()!=null;
        return new CurrentUser(user.id(),user.username(),user.displayName(),user.roles(),user.shopId(),user.authVersion(),allowed);
    }
}
