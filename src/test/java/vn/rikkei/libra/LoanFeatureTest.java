package vn.rikkei.libra;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import vn.rikkei.libra.book.BookRepository;
import vn.rikkei.libra.loan.Loan;
import vn.rikkei.libra.loan.LoanRepository;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class LoanFeatureTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private LoanRepository loanRepository;

    @Autowired
    private BookRepository bookRepository;

    @Test
    void renew_successAndLimitAndErrors() throws Exception {
        LocalDate today = LocalDate.now();
        // Loan 1 in data.sql: dueDate = today + 9, renewCount = 0, returnedAt = null
        mvc.perform(post("/api/loans/1/renew"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dueDate").value(today.plusDays(16).toString()))
                .andExpect(jsonPath("$.renewCount").value(1));

        // Second renew succeeds
        mvc.perform(post("/api/loans/1/renew"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dueDate").value(today.plusDays(23).toString()))
                .andExpect(jsonPath("$.renewCount").value(2));

        // Third renew hits RENEW_LIMIT
        mvc.perform(post("/api/loans/1/renew"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("RENEW_LIMIT"));

        // Overdue loan (id=2 in data.sql) -> 409 OVERDUE
        mvc.perform(post("/api/loans/2/renew"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("OVERDUE"));

        // Returned loan (id=3 in data.sql) -> 409 ALREADY_RETURNED
        mvc.perform(post("/api/loans/3/renew"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("ALREADY_RETURNED"));

        // Non-existent loan -> 404 NOT_FOUND
        mvc.perform(post("/api/loans/9999/renew"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));
    }

    @Test
    void renew_dueDateTodayIsAllowed() throws Exception {
        LocalDate today = LocalDate.now();
        Loan dueToday = new Loan();
        dueToday.setBook(bookRepository.findById(1L).orElseThrow());
        dueToday.setReaderEmail("duetoday@example.com");
        dueToday.setBorrowedAt(today.minusDays(14));
        dueToday.setDueDate(today);
        dueToday.setRenewCount(0);
        dueToday = loanRepository.save(dueToday);

        mvc.perform(post("/api/loans/" + dueToday.getId() + "/renew"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dueDate").value(today.plusDays(7).toString()))
                .andExpect(jsonPath("$.renewCount").value(1));
    }

    @Test
    void readerLoans_filterStatusAndCalculateLateFee() throws Exception {
        // an.nguyen@example.com has loan 2 (OVERDUE, dueDate = today - 6) and loan 1 (ACTIVE, dueDate = today + 9)
        mvc.perform(get("/api/readers/an.nguyen@example.com/loans"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].id").value(2))
                .andExpect(jsonPath("$[0].status").value("OVERDUE"))
                .andExpect(jsonPath("$[0].overdueDays").value(6))
                .andExpect(jsonPath("$[0].lateFee").value(30000))
                .andExpect(jsonPath("$[1].id").value(1))
                .andExpect(jsonPath("$[1].status").value("ACTIVE"))
                .andExpect(jsonPath("$[1].overdueDays").value(0))
                .andExpect(jsonPath("$[1].lateFee").value(0));

        mvc.perform(get("/api/readers/an.nguyen@example.com/loans").param("status", "OVERDUE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(2));

        // binh.tran@example.com loan 3: due -16, returned -12 -> 4 days late -> 20000
        mvc.perform(get("/api/readers/binh.tran@example.com/loans").param("status", "RETURNED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].overdueDays").value(4))
                .andExpect(jsonPath("$[0].lateFee").value(20000));

        // Unknown reader -> empty list
        mvc.perform(get("/api/readers/nobody@example.com/loans"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));

        // Invalid status -> 400 BAD_REQUEST
        mvc.perform(get("/api/readers/an.nguyen@example.com/loans").param("status", "UNKNOWN"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("BAD_REQUEST"));
    }
}
