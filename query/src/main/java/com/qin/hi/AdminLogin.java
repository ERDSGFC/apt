package com.qin.hi;

import com.qin.hi.annotations.DbResult;

@DbResult
public record AdminLogin(Long admin, String name, Integer status) {
}
