package com.travelplan.catalog.search;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.travelplan.catalog.security.TestSecurity;
import com.travelplan.catalog.web.SearchUnavailableException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * The search API (docs/contracts.md, sections 6 and 9) with the real
 * SecurityConfig and a mocked index: bad parameters give a 400 ProblemDetail
 * before Elasticsearch is called, a down index gives 503, and the three roles
 * may search.
 */
@WebMvcTest(controllers = SearchController.class, properties = {"spring.cloud.vault.enabled=false",
        "spring.config.on-not-found=ignore"})
@Import(TestSecurity.class)
class SearchControllerTest {

    private static final String SEARCH = "/api/search/travels";
    private static final String SUGGEST = "/api/search/suggest";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private SearchIndex index;

    @ParameterizedTest
    @ValueSource(strings = {SEARCH, // q missing
            SEARCH + "?q=x&page=-1", SEARCH + "?q=x&size=0", SEARCH + "?q=x&size=101",
            SEARCH + "?q=x&page=1000&size=20", // past Elasticsearch's 10 000 results
            SEARCH + "?q=x&page=2147483647", // (page + 1) * size overflows an int
            SEARCH + "?q=x&page=abc", SUGGEST, // q missing
            SUGGEST + "?q=a"}) // 1 letter
    void badParametersGive400ProblemDetailWithoutCallingTheIndex(String url) throws Exception {
        expectProblem(call(url, "TRAVELER"), 400);
        verifyNoInteractions(index);
    }

    /**
     * As a parameter, not in the URL: MockMvc would encode a {@code %20} in the URL
     * template again.
     */
    @ParameterizedTest
    @ValueSource(strings = {SEARCH, SUGGEST})
    void blankQueryGives400(String path) throws Exception {
        expectProblem(mvc.perform(
                get(path).param("q", "   ").header("Authorization", "Bearer " + TestSecurity.token("TRAVELER"))), 400);
        verifyNoInteractions(index);
    }

    @Test
    void queryOf101CharactersGives400() throws Exception {
        String q = "a".repeat(101);
        expectProblem(call(SEARCH + "?q=" + q, "TRAVELER"), 400);
        expectProblem(call(SUGGEST + "?q=" + q, "TRAVELER"), 400);
        verifyNoInteractions(index);
    }

    @Test
    void deepPageGivesAClearDetail() throws Exception {
        expectProblem(call(SEARCH + "?q=x&page=1000&size=20", "TRAVELER"), 400)
                .andExpect(jsonPath("$.detail").value(containsString("Page too deep")));
    }

    @Test
    void lastPageInsideTheLimitIsAccepted() throws Exception {
        given(index.search("x", 499, 20)).willReturn(new SearchPage(List.of(), 499, 20, 0, 0));

        call(SEARCH + "?q=x&page=499&size=20", "TRAVELER").andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(499));
        verify(index).search("x", 499, 20);
    }

    @Test
    void searchDownGives503ProblemDetail() throws Exception {
        given(index.search(anyString(), anyInt(), anyInt()))
                .willThrow(new SearchUnavailableException(new RuntimeException("connection refused")));

        expectProblem(call(SEARCH + "?q=desert", "TRAVELER"), 503)
                .andExpect(jsonPath("$.detail").value("Search is temporarily unavailable."));
    }

    @Test
    void suggestDownGives503ProblemDetail() throws Exception {
        given(index.suggest(any())).willThrow(new SearchUnavailableException(new RuntimeException("timeout")));

        expectProblem(call(SUGGEST + "?q=de", "TRAVELER"), 503)
                .andExpect(jsonPath("$.detail").value("Search is temporarily unavailable."));
    }

    @ParameterizedTest
    @ValueSource(strings = {"TRAVELER", "TRAVEL_MANAGER", "ADMIN"})
    void everyRoleCanSearchAndSuggest(String role) throws Exception {
        UUID travelId = UUID.randomUUID();
        given(index.search("desert", 0, 20)).willReturn(new SearchPage(List.of(), 0, 20, 0, 0));
        given(index.suggest("de")).willReturn(List.of(new Suggestion("TRAVEL", "Desert week", travelId)));

        call(SEARCH + "?q=desert", role).andExpect(status().isOk()).andExpect(jsonPath("$.size").value(20));
        call(SUGGEST + "?q=de", role).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].travelId").value(travelId.toString()));
    }

    @Test
    void noTokenGives401OnBothRoutes() throws Exception {
        expectProblem(mvc.perform(get(SEARCH + "?q=desert")), 401);
        expectProblem(mvc.perform(get(SUGGEST + "?q=de")), 401);
        verifyNoInteractions(index);
    }

    private ResultActions call(String url, String role) throws Exception {
        return mvc.perform(get(url).header("Authorization", "Bearer " + TestSecurity.token(role)));
    }

    private static ResultActions expectProblem(ResultActions result, int status) throws Exception {
        return result.andExpect(status().is(status))
                .andExpect(header().string("Content-Type", containsString("application/problem+json")))
                .andExpect(jsonPath("$.status").value(status));
    }
}
