package com.personal.assistant.module.auth.controller;

import com.personal.assistant.common.response.ApiResponse;
import com.personal.assistant.common.security.SecurityContextHelper;
import com.personal.assistant.module.auth.service.SecondFactor;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/api/factor")
public class FactorController {
    private final SecondFactor factor;
    public FactorController(SecondFactor factor){this.factor=factor;}
    public record Request(String password,String code){}
    @ModelAttribute
    public void secure(jakarta.servlet.http.HttpServletRequest request,jakarta.servlet.http.HttpServletResponse response){
        response.setHeader("Cache-Control","no-store");
        if("80".equals(request.getHeader("X-PA-Port")))
            throw new com.personal.assistant.common.exception.BusinessException(com.personal.assistant.common.exception.ErrorCode.FORBIDDEN,"请通过 SSH 隧道或 HTTPS 管理双因素认证");
    }
    private long uid(){return SecurityContextHelper.currentUserId();}
    @GetMapping public ApiResponse<?> status(){return ApiResponse.success(Map.of("enabled",factor.enabled(uid())));}
    @PostMapping("/begin") public ApiResponse<?> begin(@RequestBody Request input){return ApiResponse.success(factor.begin(uid(),input.password()));}
    @PostMapping("/{action:enable|disable}") public ApiResponse<?> change(@PathVariable String action,@RequestBody Request input){
        factor.change(uid(),input.password(),input.code(),"enable".equals(action));return ApiResponse.success();
    }
}
