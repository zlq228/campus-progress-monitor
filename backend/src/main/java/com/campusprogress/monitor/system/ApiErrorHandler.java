package com.campusprogress.monitor.system;

import org.slf4j.LoggerFactory;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import jakarta.validation.ConstraintViolationException;
import java.util.*;
import static com.campusprogress.monitor.persistence.Database.map;

@RestControllerAdvice
public class ApiErrorHandler {
    @ExceptionHandler(ApiException.class)
    public ResponseEntity<?> application(ApiException e){
        var builder=ResponseEntity.status(e.status).contentType(MediaType.APPLICATION_PROBLEM_JSON);
        if(e.status==429)builder.header("Retry-After","60");
        return builder.body(map("type","about:blank","title",e.getMessage(),"status",e.status,"code",e.code,"detail",e.getMessage(),"traceId",UUID.randomUUID().toString()));
    }
    @ExceptionHandler({HandlerMethodValidationException.class,MethodArgumentNotValidException.class,MethodArgumentTypeMismatchException.class,HttpMessageNotReadableException.class,ConstraintViolationException.class})
    public ResponseEntity<?> input(Exception e){return application(new ApiException(400,"INVALID_INPUT","请求参数不正确，请检查后重试。"));}
    @ExceptionHandler(org.springframework.web.servlet.resource.NoResourceFoundException.class)
    public ResponseEntity<?> notFound(Exception e){return application(new ApiException(404,"NOT_FOUND","没有找到对应页面或接口。"));}
    @ExceptionHandler(Exception.class)
    public ResponseEntity<?> failure(Exception e){
        String trace=UUID.randomUUID().toString();
        // 不输出可能包含页面或凭据的异常正文。
        LoggerFactory.getLogger(getClass()).error("Request failed trace={} type={}",trace,e.getClass().getSimpleName());
        return ResponseEntity.status(500).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(map("type","about:blank","title","本机服务暂时无法完成操作","status",500,"code","INTERNAL_ERROR","detail","数据未被清空，请稍后重试。","traceId",trace));
    }
}
