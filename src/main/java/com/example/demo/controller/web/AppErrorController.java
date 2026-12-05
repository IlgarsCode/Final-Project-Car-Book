package com.example.demo.controller.web;

import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.web.servlet.error.ErrorController;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.RequestMapping;

@Controller
public class AppErrorController implements ErrorController {

    // Target of CustomAccessDeniedHandler's forward. A forward keeps the method of the rejected request
    // (e.g. a POST with a wrong CSRF token), so this must answer every method, not only GET.
    @RequestMapping("/error/403-view")
    public String forbidden() {
        return "error/403";
    }

    @RequestMapping("/error")
    public String handleError(HttpServletRequest request, Model model) {

        Object statusObj = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        int status = 500;

        if (statusObj != null) {
            try {
                status = Integer.parseInt(statusObj.toString());
            } catch (Exception ignored) {}
        }

        if (status == 404) return "error/404";
        if (status == 403) return "error/403";
        // other client errors (400, 401, 405, 409, 413, 429, ...) are not server faults: show a 4xx page
        if (status >= 400 && status < 500) {
            model.addAttribute("status", status);
            return "error/4xx";
        }
        return "error/500";
    }
}