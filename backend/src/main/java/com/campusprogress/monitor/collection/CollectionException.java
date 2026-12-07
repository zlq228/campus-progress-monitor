package com.campusprogress.monitor.collection;
public class CollectionException extends RuntimeException {
    public final String code;
    public final long retryAfterMillis;
    public CollectionException(String code,String message){this(code,message,0);}
    public CollectionException(String code,String message,long retryAfterMillis){super(message);this.code=code;this.retryAfterMillis=Math.max(0,retryAfterMillis);}
}
