package com.bank.transaction.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * 人工审核请求（T6）：对 PENDING_REVIEW 交易进行审核
 */
public class ReviewRequest {

    /** true=审核通过(Confirm)，false=审核拒绝(Cancel) */
    private boolean approved;
    /** 审核人标识，便于审计 */
    @NotBlank(message = "审核人不能为空")
    private String reviewer;

    public boolean isApproved() { return approved; }
    public void setApproved(boolean approved) { this.approved = approved; }

    public String getReviewer() { return reviewer; }
    public void setReviewer(String reviewer) { this.reviewer = reviewer; }
}
