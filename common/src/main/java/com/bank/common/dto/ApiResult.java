package com.bank.common.dto;

/**
 * 统一 API 响应结构。
 *
 * 设计为最小字段集合且不依赖任何第三方库（common 模块仅引入 hutool），
 * 因此可在 common 中编译，并由接入方（web 模块）的 Jackson 序列化。
 */
public class ApiResult<T> {

    /** 业务码：0 表示成功，非 0 表示各类错误 */
    private int code;
    /** 提示信息（成功时为 success，失败时为可读错误原因） */
    private String message;
    /** 业务数据，异常时通常为 null */
    private T data;
    /** 交易流水号，便于链路追踪与排查 */
    private String txNo;

    public ApiResult() {
    }

    public ApiResult(int code, String message, T data, String txNo) {
        this.code = code;
        this.message = message;
        this.data = data;
        this.txNo = txNo;
    }

    public static <T> ApiResult<T> ok(T data) {
        return new ApiResult<>(0, "success", data, null);
    }

    public static <T> ApiResult<T> ok() {
        return ok(null);
    }

    public static <T> ApiResult<T> fail(int code, String message) {
        return new ApiResult<>(code, message, null, null);
    }

    public static <T> ApiResult<T> fail(int code, String message, String txNo) {
        return new ApiResult<>(code, message, null, txNo);
    }

    public int getCode() {
        return code;
    }

    public void setCode(int code) {
        this.code = code;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public T getData() {
        return data;
    }

    public void setData(T data) {
        this.data = data;
    }

    public String getTxNo() {
        return txNo;
    }

    public void setTxNo(String txNo) {
        this.txNo = txNo;
    }
}
