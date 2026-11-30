package com.evinsurance.platform.integration.map;

import com.evinsurance.platform.foundation.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

@RestController @RequestMapping("/api/v1/maps/cases/{caseId}/workshop-directory/distance-queries") @SecurityRequirement(name="bearerAuth")
public class WorkshopDirectoryDistanceController {
    private final WorkshopDirectoryDistanceService service;
    public WorkshopDirectoryDistanceController(WorkshopDirectoryDistanceService service){this.service=service;}
    public record Start(@NotNull UUID planId){}
    public record Advance(@Min(0) int expectedProcessed,boolean resume){}
    @PostMapping @Operation(summary="以已定位的接车地点建立全量候选网点道路距离比较轮次，同起点复用，不在此请求调用高德")
    public ApiResponse<WorkshopDirectoryDistanceService.Result> start(@PathVariable UUID caseId,@Valid @RequestBody Start request){return ApiResponse.success(service.start(caseId,request.planId()));}
    @PostMapping("/{id}/advance") @Operation(summary="推进最多10家网点定位与接车到店策略32驾车测距；串行批次、进度幂等、供应商阻断须明确resume")
    public ApiResponse<WorkshopDirectoryDistanceService.Result> advance(@PathVariable UUID caseId,@PathVariable UUID id,@Valid @RequestBody Advance request,@RequestParam(defaultValue="") String query,@RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int size){return ApiResponse.success(service.advance(caseId,id,request.expectedProcessed(),request.resume(),query,page,size));}
    @GetMapping("/{id}") @Operation(summary="全部已测道路距离升序、未知置后，同距按ID；全量排序后过滤与分页，只读不外呼；RUNNING不代表完整全量排序")
    public ApiResponse<WorkshopDirectoryDistanceService.Result> read(@PathVariable UUID caseId,@PathVariable UUID id,@RequestParam(defaultValue="") String query,@RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int size){return ApiResponse.success(service.read(caseId,id,query,page,size));}
}
