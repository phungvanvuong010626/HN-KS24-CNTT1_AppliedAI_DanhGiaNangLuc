package vn.rikkei.libra.loan;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/** Thông tin lượt mượn kèm trạng thái và phí trễ hạn cho bạn đọc. */
public record ReaderLoanResponse(
        Long id,
        Long bookId,
        String bookTitle,
        LocalDate borrowedAt,
        LocalDate dueDate,
        LocalDate returnedAt,
        Integer renewCount,
        String status,
        long overdueDays,
        long lateFee) {

    private static final long LATE_FEE_PER_DAY = 5_000L;

    public static ReaderLoanResponse from(Loan loan, LocalDate today) {
        String status = resolveStatus(loan, today);
        long overdueDays = calculateOverdueDays(loan, status, today);
        long lateFee = overdueDays * LATE_FEE_PER_DAY;
        int renewCount = loan.getRenewCount() == null ? 0 : loan.getRenewCount();
        return new ReaderLoanResponse(
                loan.getId(),
                loan.getBook().getId(),
                loan.getBook().getTitle(),
                loan.getBorrowedAt(),
                loan.getDueDate(),
                loan.getReturnedAt(),
                renewCount,
                status,
                overdueDays,
                lateFee);
    }

    private static String resolveStatus(Loan loan, LocalDate today) {
        if (loan.getReturnedAt() != null) {
            return "RETURNED";
        }
        if (loan.getDueDate().isBefore(today)) {
            return "OVERDUE";
        }
        return "ACTIVE";
    }

    private static long calculateOverdueDays(Loan loan, String status, LocalDate today) {
        if ("OVERDUE".equals(status)) {
            return ChronoUnit.DAYS.between(loan.getDueDate(), today);
        }
        if ("RETURNED".equals(status) && loan.getReturnedAt().isAfter(loan.getDueDate())) {
            return ChronoUnit.DAYS.between(loan.getDueDate(), loan.getReturnedAt());
        }
        return 0L;
    }
}
