package com.travelplan.catalog.search;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/search")
@Validated
class SearchController {
    /**
     * Elasticsearch's default index.max_result_window: from + size may not go past
     * it.
     */
    static final long MAX_RESULT_WINDOW = 10_000;

    private final SearchIndex index;

    SearchController(SearchIndex index) {
        this.index = index;
    }

    @GetMapping("/travels")
    SearchPage travels(@RequestParam @NotBlank @Size(max = 100) String q,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        // long: a huge page times size must not overflow into a small or negative
        // number.
        if ((page + 1L) * size > MAX_RESULT_WINDOW) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Page too deep: (page + 1) * size must be at most " + MAX_RESULT_WINDOW + ".");
        }
        return index.search(q, page, size);
    }

    @GetMapping("/suggest")
    List<Suggestion> suggest(@RequestParam @NotBlank @Size(min = 2, max = 100) String q) {
        return index.suggest(q);
    }
}
