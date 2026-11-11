package com.campusprogress.monitor.collection;
import java.util.List;
public record CollectionBatch(List<Observation> observations, boolean complete) {}
