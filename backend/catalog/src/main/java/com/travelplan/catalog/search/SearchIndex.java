package com.travelplan.catalog.search;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import co.elastic.clients.elasticsearch._types.OpType;
import co.elastic.clients.elasticsearch._types.VersionType;
import co.elastic.clients.elasticsearch._types.query_dsl.TextQueryType;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import co.elastic.clients.elasticsearch.core.search.Hit;
import com.travelplan.catalog.web.SearchUnavailableException;
import java.io.IOException;
import java.io.StringReader;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
class SearchIndex {
    static final String INDEX = "travels";
    private static final String MAPPING = """
            {"mappings":{"properties":{
              "title":{"type":"text"},
              "description":{"type":"text"},"startDate":{"type":"date","format":"strict_date"},
              "destinations":{"properties":{"name":{"type":"text"}}},
              "activities":{"properties":{"type":{"type":"text"},"name":{"type":"text"}}},
              "accommodations":{"properties":{"type":{"type":"text"},"name":{"type":"text"}}},
              "transports":{"properties":{"type":{"type":"text"},"name":{"type":"text"}}}
            }}}
            """;
    /**
     * Weight of the prefix clause in search: below the full-word clause, so full
     * words rank first.
     */
    private static final float PREFIX_BOOST = 0.5f;
    private static final Logger log = LoggerFactory.getLogger(SearchIndex.class);
    private final ElasticsearchClient client;

    SearchIndex(ElasticsearchClient client) {
        this.client = client;
    }

    /**
     * Startup and retry loop: Elasticsearch may be down, catalog still starts
     * (TP-104).
     */
    @Scheduled(initialDelay = 1000, fixedDelay = 10000)
    void ensureIndex() {
        try {
            createIndexIfMissing();
        } catch (Exception e) {
            log.info("Elasticsearch is not ready; catalog will retry index setup");
        }
    }

    /**
     * Creates {@code travels} with the explicit mapping if it does not exist yet.
     * Called before every write, so an event that arrives before the scheduled
     * setup never lets Elasticsearch create the index with a guessed mapping.
     * Throws when Elasticsearch cannot answer.
     */
    void createIndexIfMissing() throws IOException {
        if (client.indices().exists(e -> e.index(INDEX)).value())
            return;
        try {
            client.indices().create(c -> c.index(INDEX).withJson(new StringReader(MAPPING)));
        } catch (ElasticsearchException e) {
            // The other replica created it between our check and our create: same mapping,
            // nothing to do.
            if (!"resource_already_exists_exception".equals(e.error().type()))
                throw e;
        }
    }

    void saved(TravelSavedEvent event) {
        try {
            createIndexIfMissing();
            if (handled(event.eventId()))
                return;
            if (client.exists(e -> e.index("travel-tombstones").id(event.travelId().toString())).value()) {
                markHandled(event.eventId());
                return;
            }
            try {
                client.index(i -> i.index(INDEX).id(event.travelId().toString()).document(SearchTravel.from(event))
                        .version(event.version()).versionType(VersionType.ExternalGte));
            } catch (ElasticsearchException conflict) {
                // external_gte reports stale versions as 409; they are intentionally discarded.
                if (conflict.status() != 409)
                    throw conflict;
            }
            // Close the race where deletion lands between the first tombstone check and
            // this write.
            if (client.exists(e -> e.index("travel-tombstones").id(event.travelId().toString())).value())
                client.delete(d -> d.index(INDEX).id(event.travelId().toString()));
            markHandled(event.eventId());
        } catch (Exception e) {
            throw new SearchUnavailableException(e);
        }
    }

    void deleted(TravelDeletedEvent event) {
        try {
            if (handled(event.eventId()))
                return;
            if (!client.indices().exists(e -> e.index("travel-tombstones")).value()) {
                client.indices().create(c -> c.index("travel-tombstones"));
            }
            client.index(i -> i.index("travel-tombstones").id(event.travelId().toString()).document(event));
            if (client.indices().exists(e -> e.index(INDEX)).value())
                client.delete(d -> d.index(INDEX).id(event.travelId().toString()));
            markHandled(event.eventId());
        } catch (Exception e) {
            throw new SearchUnavailableException(e);
        }
    }

    private boolean handled(UUID eventId) throws Exception {
        return client.exists(e -> e.index("catalog-handled-events").id(eventId.toString())).value();
    }

    private void markHandled(UUID eventId) throws Exception {
        if (!client.indices().exists(e -> e.index("catalog-handled-events")).value())
            client.indices().create(c -> c.index("catalog-handled-events"));
        client.index(i -> i.index("catalog-handled-events").id(eventId.toString()).opType(OpType.Create)
                .document(java.util.Map.of("eventId", eventId.toString())));
    }

    SearchPage search(String q, int page, int size) {
        try {
            SearchResponse<SearchTravel> response = client.search(s -> s.index(INDEX).from(page * size).size(size)
                    // Full words in every field, OR the last word as an unfinished prefix ("sah"
                    // finds
                    // "Sahara") on the title and destinations. A full-word match also matches the
                    // prefix
                    // clause, so its scores add up and it ranks above a prefix-only match.
                    .query(query -> query.bool(b -> b
                            .should(m -> m.multiMatch(mm -> mm.query(q).fields("title^4", "description",
                                    "destinations.name^3", "activities.name", "activities.type", "accommodations.name",
                                    "accommodations.type", "transports.name", "transports.type")))
                            .should(p -> p.multiMatch(mm -> mm.query(q).type(TextQueryType.BoolPrefix)
                                    .fields("title^4", "destinations.name^3").boost(PREFIX_BOOST)))
                            .minimumShouldMatch("1")
                            .filter(f -> f.range(r -> r
                                    .date(d -> d.field("startDate").gte(LocalDate.now(ZoneOffset.UTC).toString()))))))
                    .sort(so -> so.score(sc -> sc.order(co.elastic.clients.elasticsearch._types.SortOrder.Desc)))
                    .trackTotalHits(t -> t.enabled(true)), SearchTravel.class);
            List<SearchTravel> content = response.hits().hits().stream().map(Hit::source).toList();
            long total = response.hits().total() == null ? content.size() : response.hits().total().value();
            return new SearchPage(content, page, size, total, (int) Math.ceil((double) total / size));
        } catch (Exception e) {
            throw new SearchUnavailableException(e);
        }
    }

    List<Suggestion> suggest(String q) {
        try {
            SearchResponse<SearchTravel> response = client.search(
                    s -> s.index(INDEX).size(40).query(query -> query.bool(bool -> bool
                            .must(must -> must.multiMatch(mm -> mm.query(q).type(TextQueryType.BoolPrefix)
                                    .fields("title", "destinations.name")))
                            .filter(filter -> filter.range(range -> range.date(
                                    date -> date.field("startDate").gte(LocalDate.now(ZoneOffset.UTC).toString())))))),
                    SearchTravel.class);
            LinkedHashMap<String, Suggestion> results = new LinkedHashMap<>();
            for (Hit<SearchTravel> hit : response.hits().hits()) {
                SearchTravel travel = hit.source();
                results.putIfAbsent("T:" + travel.id(), new Suggestion("TRAVEL", travel.title(), travel.id()));
                for (NamedValue destination : travel.destinations()) {
                    if (destination.name().toLowerCase().startsWith(q.toLowerCase()))
                        results.putIfAbsent("D:" + destination.name().toLowerCase(),
                                new Suggestion("DESTINATION", destination.name(), null));
                }
                if (results.size() >= 8)
                    break;
            }
            return new ArrayList<>(results.values()).stream().limit(8).toList();
        } catch (Exception e) {
            throw new SearchUnavailableException(e);
        }
    }
}
