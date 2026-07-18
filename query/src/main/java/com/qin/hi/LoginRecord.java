package com.qin.hi;


import com.qin.hi.annotations.DbResult;

import java.time.LocalDateTime;

@DbResult
public class LoginRecord {
    private Long id;
    private Long adminId;
    private String loginIp;
    private String loginAddress;
    private LocalDateTime loginTime;
    private Short loginType;
    private LocalDateTime inputTime;

    public LoginRecord(Long id, Long adminId, String loginIp, String loginAddress, LocalDateTime loginTime, Short loginType, LocalDateTime inputTime) {
        this.id = id;
        this.adminId = adminId;
        this.loginIp = loginIp;
        this.loginAddress = loginAddress;
        this.loginTime = loginTime;
        this.loginType = loginType;
        this.inputTime = inputTime;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getAdminId() {
        return adminId;
    }

    public void setAdminId(Long adminId) {
        this.adminId = adminId;
    }

    public String getLoginIp() {
        return loginIp;
    }

    public void setLoginIp(String loginIp) {
        this.loginIp = loginIp;
    }

    public String getLoginAddress() {
        return loginAddress;
    }

    public void setLoginAddress(String loginAddress) {
        this.loginAddress = loginAddress;
    }

    public LocalDateTime getLoginTime() {
        return loginTime;
    }

    public void setLoginTime(LocalDateTime loginTime) {
        this.loginTime = loginTime;
    }

    public Short getLoginType() {
        return loginType;
    }

    public void setLoginType(Short loginType) {
        this.loginType = loginType;
    }

    public LocalDateTime getInputTime() {
        return inputTime;
    }

    public void setInputTime(LocalDateTime inputTime) {
        this.inputTime = inputTime;
    }
}
