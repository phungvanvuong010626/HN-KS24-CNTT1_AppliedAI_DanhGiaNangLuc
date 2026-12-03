package vn.rikkei.libra.ai;

/** Lỗi nội bộ khi đầu ra LLM không đúng định dạng để kích hoạt thử lại một lần. */
class InvalidAiOutputException extends RuntimeException {
    InvalidAiOutputException(String message) {
        super(message);
    }
}
