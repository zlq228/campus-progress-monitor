package com.campusprogress.monitor.collection;
public class CollectionException extends RuntimeException {
    public final String code;
    public CollectionException(String code,String message){super(message);this.code=code;}
}
