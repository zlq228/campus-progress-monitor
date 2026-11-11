package com.campusprogress.monitor.collection;

import java.util.Map;

public record Observation(String sourceId, String company, String position, String batch,
                          String detailUrl, boolean submitted, boolean monitorEligible, Map<String,Object> snapshot) {
    public Observation(String sourceId, String company, String position, String batch,
                       String detailUrl, boolean submitted, Map<String,Object> snapshot) {
        this(sourceId, company, position, batch, detailUrl, submitted, submitted, snapshot);
    }
    public String result() {return snapshot.get("recruitmentStatus").toString();}
    public boolean ended() {return java.util.Set.of("FAILED","WITHDRAWN","CANCELLED","ENDED").contains(result());}
}
