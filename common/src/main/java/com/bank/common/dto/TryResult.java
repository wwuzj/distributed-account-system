package com.bank.common.dto;

import java.math.BigDecimal;

public class TryResult {

    private boolean success;
    private String status;
    private String message;

    public static TryResult success() {
        TryResult r = new TryResult();
        r.success = true;
        r.status = "FROZEN";
        return r;
    }

    public static TryResult fail(String message) {
        TryResult r = new TryResult();
        r.success = false;
        r.message = message;
        return r;
    }

    public static TryResult alreadyProcessed(String status) {
        TryResult r = new TryResult();
        r.success = true;
        r.status = status;
        r.message = "已处理";
        return r;
    }

    public boolean isSuccess() { return success; }
    public void setSuccess(boolean success) { this.success = success; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }
}
