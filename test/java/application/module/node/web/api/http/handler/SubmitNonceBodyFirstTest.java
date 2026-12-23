package application.module.node.web.api.http.handler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.when;

import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * Unit tests for {@link SubmitNonce#bodyFirst(HttpServletRequest, String)}. The servlet API lists
 * query-string values before body values, so the last value is the body's — that is what must win,
 * keeping the passphrase out of URLs and access logs.
 */
@ExtendWith(MockitoExtension.class)
class SubmitNonceBodyFirstTest {

    @Mock
    private HttpServletRequest req;

    @Test
    void bodyFirst_prefersBodyValueOverQuery() {
        when(req.getParameterValues("secretPhrase")).thenReturn(new String[] {"queryValue", "bodyValue"});
        assertEquals("bodyValue", SubmitNonce.bodyFirst(req, "secretPhrase"));
    }

    @Test
    void bodyFirst_returnsSingleValue() {
        when(req.getParameterValues("nonce")).thenReturn(new String[] {"42"});
        assertEquals("42", SubmitNonce.bodyFirst(req, "nonce"));
    }

    @Test
    void bodyFirst_returnsNullWhenAbsent() {
        when(req.getParameterValues("accountId")).thenReturn(null);
        assertNull(SubmitNonce.bodyFirst(req, "accountId"));
    }

    @Test
    void bodyFirst_returnsNullWhenEmpty() {
        when(req.getParameterValues("accountId")).thenReturn(new String[] {});
        assertNull(SubmitNonce.bodyFirst(req, "accountId"));
    }
}