package com.han.framework.biz.operationlog.aspect;

import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.annotation.Pointcut;
import org.aspectj.lang.reflect.MethodSignature;

@Aspect
@Slf4j
public class ApiOperationLogAspect {

    /** 以标注了 @ApiOperationLog 的方法为切点 */
    @Pointcut("@annotation(com.han.framework.biz.operationlog.aspect.ApiOperationLog)")
    public void apiOperationLog() {
    }

    @Around("apiOperationLog()")
    public Object doAround(ProceedingJoinPoint joinPoint) throws Throwable {
        long startTime = System.currentTimeMillis();

        MethodSignature signature = (MethodSignature) joinPoint.getSignature();
        String description = signature.getMethod().getAnnotation(ApiOperationLog.class).description();
        String className = joinPoint.getTarget().getClass().getName();
        String methodName = signature.getName();

        // 参数、返回值、异常文本均可能包含密码、验证码、令牌或私人内容。
        boolean completed = false;
        try {
            Object result = joinPoint.proceed();
            completed = true;
            return result;
        } finally {
            log.info("操作 [{}] {}.{}，耗时 {}ms，正常返回={}",
                    description, className, methodName, System.currentTimeMillis() - startTime, completed);
        }
    }
}
