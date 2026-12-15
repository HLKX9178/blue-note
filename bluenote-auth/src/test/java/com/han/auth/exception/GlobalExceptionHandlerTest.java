package com.han.auth.exception;

import com.han.auth.enums.ResponseCodeEnum;
import com.han.framework.common.exception.BizException;
import com.han.framework.common.response.Response;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();
    private final HttpServletRequest request = new MockHttpServletRequest();

    @Test
    void handleBizException_returnsFailWithCode() {
        BizException e = new BizException(ResponseCodeEnum.SYSTEM_ERROR);
        Response<Object> r = handler.handleBizException(request, e);
        assertFalse(r.isSuccess());
        assertEquals("AUTH-10000", r.getErrorCode());
    }

    @Test
    void rejectedCredentialIsNotReturned() {
        var errors = new org.springframework.validation.BeanPropertyBindingResult(new Object(), "login");
        errors.addError(new org.springframework.validation.FieldError(
                "login", "password", "private-value", false, null, null, "格式错误"));
        var error = new org.springframework.web.bind.MethodArgumentNotValidException(
                new org.springframework.core.MethodParameter(
                        GlobalExceptionHandler.class.getDeclaredMethods()[0], -1), errors);
        var response = handler.handleMethodArgumentNotValidException(request, error);
        assertFalse(response.getMessage().contains("private-value"));
        assertFalse(response.isSuccess());
    }

    @Test
    void handleOtherException_returnsSystemError() {
        Response<Object> r = handler.handleOtherException(request, new RuntimeException("boom"));
        assertFalse(r.isSuccess());
        assertEquals("AUTH-10000", r.getErrorCode());
    }
}
