package com.campusprogress.monitor.system;

import com.campusprogress.monitor.application.QueryService;
import com.campusprogress.monitor.platform.PlatformMonitor;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.validation.annotation.Validated;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.time.Instant;
import java.util.*;

@RestController
@RequestMapping("/api/v1")
@Validated
public class MonitorController {
    private final QueryService query;
    private final PlatformMonitor monitor;
    public MonitorController(QueryService query,PlatformMonitor monitor){this.query=query;this.monitor=monitor;}
    @GetMapping("/dashboard") public Object dashboard(){return query.dashboard();}
    @GetMapping("/platforms") public Object platforms(){return query.platforms();}
    @PostMapping("/platforms/{platformId}/checks") public Object check(@PathVariable String platformId){return ResponseEntity.accepted().body(monitor.submit(platformId,"MANUAL",0));}
    @GetMapping("/check-runs/{checkRunId}") public Object checkRun(@PathVariable String checkRunId){return query.check(checkRunId);}
    @PostMapping("/platforms/{platformId}/login-sessions") public Object login(@PathVariable String platformId){return ResponseEntity.accepted().body(monitor.startLogin(platformId));}
    @GetMapping("/login-sessions/{id}") public Object session(@PathVariable String id){return query.login(id);}
    @PostMapping("/login-sessions/{id}/verify") public Object verify(@PathVariable String id){return ResponseEntity.accepted().body(monitor.verify(id));}
    @PostMapping("/login-sessions/{id}/cancel") public Object cancel(@PathVariable String id){return monitor.cancel(id);}
    @GetMapping("/applications") public Object applications(
        @RequestParam(defaultValue="MONITORING") @Pattern(regexp="MONITORING|STOPPED") String monitoringStatus,
        @RequestParam(required=false) String platformId,@RequestParam(required=false) @Size(max=100) String q,
        @RequestParam(required=false) @Pattern(regexp="SCREENING|ASSESSMENT|INTERVIEW|OFFER|OTHER|UNKNOWN") String stage,
        @RequestParam(required=false) @Pattern(regexp="IN_PROGRESS|OFFERED|FAILED|WITHDRAWN|CANCELLED|ENDED|UNKNOWN") String recruitmentStatus,
        @RequestParam(defaultValue="false") boolean unreadOnly,@RequestParam(defaultValue="1") @Min(1) @Max(1000000) int page,
        @RequestParam(defaultValue="20") @Min(1) @Max(100) int pageSize){return query.applications(monitoringStatus,platformId,q,stage,recruitmentStatus,unreadOnly,page,pageSize);}
    @GetMapping("/applications/{id}") public Object application(@PathVariable String id){return query.detail(id);}
    @GetMapping("/applications/{id}/observations") public Object observations(@PathVariable String id,@RequestParam(defaultValue="1") @Min(1) @Max(1000000) int page,@RequestParam(defaultValue="20") @Min(1) @Max(100) int pageSize){return query.observations(id,page,pageSize);}
    @GetMapping("/events") public Object events(@RequestParam(defaultValue="false") boolean unreadOnly,@RequestParam(required=false) String platformId,@RequestParam(required=false) String applicationId,@RequestParam(defaultValue="1") @Min(1) @Max(1000000) int page,@RequestParam(defaultValue="20") @Min(1) @Max(100) int pageSize){return query.events(unreadOnly,platformId,applicationId,page,pageSize);}
    @PutMapping("/events/{id}/read") public Object read(@PathVariable String id){return query.read(id);}
    public record ReadAll(@NotNull Instant cutoff){}
    @PostMapping("/events/read-all") public Object readAll(@Valid @RequestBody ReadAll body){return query.readAll(body.cutoff().toEpochMilli());}
}
