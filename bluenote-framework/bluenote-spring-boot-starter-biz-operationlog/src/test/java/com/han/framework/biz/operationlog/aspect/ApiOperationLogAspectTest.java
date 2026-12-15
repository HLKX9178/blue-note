package com.han.framework.biz.operationlog.aspect;

import org.junit.jupiter.api.Test;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ApiOperationLogAspectTest {

    static class Sensitive {
        public String getPassword() { throw new AssertionError("Serialized a credential"); }
        @Override public String toString() { throw new AssertionError("Formatted a credential"); }
    }

    static class Target {
        @ApiOperationLog(description = "登录")
        public Sensitive login(Sensitive request) { return request; }


        @ApiOperationLog(description = "测试方法")
        public String hello(String name) {
            return "hello " + name;
        }
    }

    @Test
    void neverInspectsCredentialOrTokenPayloads() {
        AspectJProxyFactory factory = new AspectJProxyFactory(new Target());
        factory.addAspect(new ApiOperationLogAspect());
        Target proxy = factory.getProxy();
        Sensitive secret = new Sensitive();
        org.junit.jupiter.api.Assertions.assertSame(secret, proxy.login(secret));
    }

    @Test
    void around_preservesReturnValue() {
        AspectJProxyFactory factory = new AspectJProxyFactory(new Target());
        factory.addAspect(new ApiOperationLogAspect());
        Target proxy = factory.getProxy();

        assertEquals("hello han", proxy.hello("han"));
    }
}
