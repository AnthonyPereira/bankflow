package com.bankflow.notification.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class CorrelationIdFilterTests {

    private final CorrelationIdFilter filter = new CorrelationIdFilter();

    @Test
    void genereUnCorrelationIdLeRenvoieEtLeNettoie() throws Exception {
        var request = new MockHttpServletRequest();
        var response = new MockHttpServletResponse();
        var duringRequest = new AtomicReference<String>();

        filter.doFilter(
                request,
                response,
                chain(req -> duringRequest.set(MDC.get(CorrelationIdFilter.MDC_KEY))));

        var id = response.getHeader(CorrelationIdFilter.HEADER);
        assertThat(id).isNotBlank().matches("[A-Za-z0-9-]{1,64}");
        assertThat(duringRequest.get()).isEqualTo(id);
        assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isNull();
    }

    @Test
    void reprendLeCorrelationIdRecuDeLaGateway() throws Exception {
        var request = new MockHttpServletRequest();
        request.addHeader(CorrelationIdFilter.HEADER, "corr-de-la-gateway");
        var response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain(req -> {}));

        assertThat(response.getHeader(CorrelationIdFilter.HEADER)).isEqualTo("corr-de-la-gateway");
        assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isNull();
    }

    @Test
    void remplaceUneValeurInvalideParUnUuid() throws Exception {
        var request = new MockHttpServletRequest();
        request.addHeader(CorrelationIdFilter.HEADER, "id avec espaces\ninjection");
        var response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain(req -> {}));

        assertThat(response.getHeader(CorrelationIdFilter.HEADER))
                .isNotEqualTo("id avec espaces\ninjection")
                .matches("[A-Za-z0-9-]{1,64}");
    }

    @Test
    void nettoieLeMemeSiLaChaineLeveUneException() {
        var request = new MockHttpServletRequest();
        var response = new MockHttpServletResponse();
        FilterChain chain =
                (req, res) -> {
                    throw new IllegalStateException("échec du traitement");
                };

        assertThatThrownBy(() -> filter.doFilter(request, response, chain))
                .isInstanceOf(IllegalStateException.class);
        assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isNull();
    }

    private interface CapturingChain extends FilterChain {
        void doCapture(ServletRequest request) throws Exception;

        @Override
        default void doFilter(ServletRequest request, ServletResponse response)
                throws jakarta.servlet.ServletException, java.io.IOException {
            try {
                doCapture(request);
            } catch (jakarta.servlet.ServletException | java.io.IOException exception) {
                throw exception;
            } catch (Exception exception) {
                throw new IllegalStateException(exception);
            }
        }
    }

    private static CapturingChain chain(CapturingChain capture) {
        return capture;
    }
}
