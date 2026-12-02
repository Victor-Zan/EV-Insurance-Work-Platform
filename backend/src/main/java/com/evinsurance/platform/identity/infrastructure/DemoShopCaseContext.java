package com.evinsurance.platform.identity.infrastructure;

import com.evinsurance.platform.identity.domain.CurrentUser;
import com.evinsurance.platform.foundation.api.ApiException;
import com.evinsurance.platform.workorder.infrastructure.WorkOrderMapper;
import com.evinsurance.platform.document.infrastructure.FileMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Resolve the assigned shop per request; never change the account binding or case assignment. */
@Configuration
public class DemoShopCaseContext implements WebMvcConfigurer,HandlerInterceptor {
    private static final Pattern CASE=Pattern.compile("^/api/v1/(?:work-orders/|(?:quotations|repairs|funds|materials)/cases/)([0-9a-fA-F-]{36})(?:/.*)?$");
    private static final Pattern FILE=Pattern.compile("^/api/v1/materials/([0-9a-fA-F-]{36})/(?:download|preview|void)$");
    private final org.springframework.beans.factory.ObjectProvider<WorkOrderMapper> orders;
    private final org.springframework.beans.factory.ObjectProvider<FileMapper> files;
    public DemoShopCaseContext(org.springframework.beans.factory.ObjectProvider<WorkOrderMapper> orders,org.springframework.beans.factory.ObjectProvider<FileMapper> files){this.orders=orders;this.files=files;}
    @Override public void addInterceptors(InterceptorRegistry registry){registry.addInterceptor(this).addPathPatterns("/api/v1/**");}
    @Override public boolean preHandle(HttpServletRequest request,HttpServletResponse response,Object handler) {
        var auth=SecurityContextHolder.getContext().getAuthentication();
        if(auth==null || !(auth.getPrincipal() instanceof CurrentUser actor) || !actor.allShopsDemo())return true;
        String path=request.getRequestURI().substring(request.getContextPath().length());UUID caseId=null;
        var match=CASE.matcher(path);var file=FILE.matcher(path);
        if(match.matches())caseId=UUID.fromString(match.group(1));
        else if(file.matches()){
            var row=files.getObject().find(UUID.fromString(file.group(1)));
            if(row==null)throw ApiException.missing("Material");
            caseId=row.workOrderId();
        } else if(path.equals("/api/v1/notifications/todos") && request.getParameter("caseId")!=null) {
            try{caseId=UUID.fromString(request.getParameter("caseId"));}catch(IllegalArgumentException invalid){throw ApiException.invalid("Invalid case identifier");}
        }
        if(caseId!=null){
            var order=orders.getObject().find(caseId);
            if(order==null)throw ApiException.missing("Work order");
            if(order.getShopId()==null || "DRAFT".equals(order.getStatus()))throw ApiException.denied();
            var scoped=new CurrentUser(actor.id(),actor.username(),actor.displayName(),actor.roles(),order.getShopId(),actor.authVersion(),true);
            SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(scoped,null,auth.getAuthorities()));
        }
        return true;
    }
}
