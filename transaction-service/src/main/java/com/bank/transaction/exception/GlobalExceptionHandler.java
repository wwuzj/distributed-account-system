package com.bank.transaction.exception;

import com.bank.common.dto.ApiResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.util.ContentCachingRequestWrapper;

import java.util.Map;

/**
 * 全局异常处理：
 * <ol>
 *   <li>统一返回 {@link ApiResult} 结构（code / message / txNo），不再把堆栈直接抛给调用方；</li>
 *   <li>敏感堆栈与内部异常细节仅记录日志（log.error），对外只给可读提示或通用文案；</li>
 *   <li>从缓存的请求体中 best-effort 提取 txNo，便于排查与链路追踪；</li>
 *   <li>入参校验异常（T13）返回 400 + 字段级错误，不进入 500 兜底。</li>
 * </ol>
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private final ObjectMapper objectMapper = new ObjectMapper();

    /** 参数非法（金额<=0、同账户互转等）：可安全对外暴露 message，400 */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiResult<Void>> handleIllegalArgument(IllegalArgumentException ex, HttpServletRequest request) {
        String txNo = extractTxNo(request);
        log.warn("参数校验失败, txNo={}, msg={}", txNo, ex.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResult.fail(400, ex.getMessage(), txNo));
    }

    /** 业务状态冲突（重复交易请求等）：可安全对外暴露 message，409 */
    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<ApiResult<Void>> handleIllegalState(IllegalStateException ex, HttpServletRequest request) {
        String txNo = extractTxNo(request);
        log.warn("业务状态冲突, txNo={}, msg={}", txNo, ex.getMessage());
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiResult.fail(409, ex.getMessage(), txNo));
    }

    /** 入参校验失败（@RequestBody @Valid）：400，返回字段级错误汇总（T13） */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResult<Void>> handleMethodArgumentNotValid(MethodArgumentNotValidException ex, HttpServletRequest request) {
        String txNo = extractTxNo(request);
        String msg = ex.getBindingResult().getFieldErrors().stream()
                .map(fe -> fe.getField() + ":" + fe.getDefaultMessage())
                .reduce((a, b) -> a + "; " + b)
                .orElse("参数校验失败");
        log.warn("入参校验失败, txNo={}, msg={}", txNo, msg);
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResult.fail(400, msg, txNo));
    }

    /** 约束校验失败（@Validated 类 + 参数级 @NotBlank 等）：400，返回约束消息（T13） */
    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ApiResult<Void>> handleConstraintViolation(ConstraintViolationException ex, HttpServletRequest request) {
        String txNo = extractTxNo(request);
        String msg = ex.getConstraintViolations().stream()
                .map(v -> v.getPropertyPath() + ":" + v.getMessage())
                .reduce((a, b) -> a + "; " + b)
                .orElse("参数校验失败");
        log.warn("约束校验失败, txNo={}, msg={}", txNo, msg);
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResult.fail(400, msg, txNo));
    }

    /** 运行时异常（TCC 执行失败、Try 失败等）：不暴露内部细节，仅记录堆栈，500 */
    @ExceptionHandler(RuntimeException.class)
    public ResponseEntity<ApiResult<Void>> handleRuntimeException(RuntimeException ex, HttpServletRequest request) {
        String txNo = extractTxNo(request);
        log.error("系统异常, txNo={}", txNo, ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResult.fail(500, "系统繁忙，请稍后再试", txNo));
    }

    /** 兜底：其余未预期异常，500 + 通用文案，堆栈仅入日志 */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResult<Void>> handleException(Exception ex, HttpServletRequest request) {
        String txNo = extractTxNo(request);
        log.error("未预期异常, txNo={}", txNo, ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResult.fail(500, "系统繁忙，请稍后再试", txNo));
    }

    /**
     * best-effort：从 ContentCachingRequestWrapper 缓存的请求体中解析 txNo 字段。
     * 取不到或解析失败均返回 null，不影响正常错误响应。
     */
    private String extractTxNo(HttpServletRequest request) {
        try {
            if (request instanceof ContentCachingRequestWrapper wrapper) {
                byte[] buf = wrapper.getContentAsByteArray();
                if (buf != null && buf.length > 0) {
                    Map<?, ?> map = objectMapper.readValue(buf, Map.class);
                    Object value = map.get("txNo");
                    return value == null ? null : value.toString();
                }
            }
        } catch (Exception e) {
            log.debug("提取 txNo 失败: {}", e.getMessage());
        }
        return null;
    }
}
