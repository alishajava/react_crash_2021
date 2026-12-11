package com.example.hrsync;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;

/** REST mode: GET the employee list (optionally paged) from the HR / NAC API. */
public class RestHrSource implements HrSource {
    private final HrSyncProperties.Rest cfg;
    private final RestTemplate http;
    private final ObjectMapper json = new ObjectMapper();

    public RestHrSource(HrSyncProperties.Rest cfg) {
        if (cfg.getUrl() == null || cfg.getUrl().trim().isEmpty()) {
            throw new IllegalStateException("hr-sync.rest.url is required (the endpoint that lists all employees)");
        }
        if (!cfg.getPaging().equals("next") && !cfg.getPaging().equals("page")) {
            throw new IllegalStateException("hr-sync.rest.paging must be next or page");
        }
        if (cfg.getPaging().equals("page") && cfg.getPageSize() < 1) {
            throw new IllegalStateException("hr-sync.rest.page-size must be 1 or more");
        }
        this.cfg = cfg;
        SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(cfg.getTimeoutMs());
        f.setReadTimeout(cfg.getTimeoutMs());
        this.http = new RestTemplate(f);
    }

    @Override
    public List<Map<String, Object>> readAll() throws Exception {
        List<Map<String, Object>> out = new ArrayList<>();
        HttpHeaders h = new HttpHeaders();
        h.setAccept(Collections.singletonList(MediaType.APPLICATION_JSON));
        if (!cfg.getToken().isEmpty()) {
            h.setBearerAuth(cfg.getToken());
        } else if (!cfg.getUsername().isEmpty()) {
            String basic = cfg.getUsername() + ":" + cfg.getPassword();
            h.set(HttpHeaders.AUTHORIZATION, "Basic " + Base64.getEncoder().encodeToString(basic.getBytes(StandardCharsets.UTF_8)));
        }
        boolean numbered = cfg.getPaging().equals("page");
        URI url = numbered ? pageUrl(cfg.getFirstPage()) : withKey(URI.create(cfg.getUrl()));
        for (int page = 0; url != null; page++) {
            if (page >= cfg.getMaxPages()) {
                throw new IllegalStateException("HR API has more than " + cfg.getMaxPages() + " pages (hr-sync.rest.max-pages)");
            }
            ResponseEntity<String> res;
            try {
                // non-2xx throws (RestTemplate default) -> the run fails, nothing is changed
                res = http.exchange(url, HttpMethod.GET, new HttpEntity<Void>(h), String.class);
            } catch (RestClientException e) {
                // the message can contain the URL -> never print the API key
                throw new IllegalStateException("HR API call failed: " + mask(e.getMessage()));
            }
            JsonNode body = json.readTree(res.getBody() == null ? "" : res.getBody());
            JsonNode list = HrMapper.path(body, cfg.getRoot());
            if (list == null || !list.isArray()) {
                throw new IllegalStateException("HR API response has no list at \"" + (cfg.getRoot().isEmpty() ? "(top level)" : cfg.getRoot()) + "\"");
            }
            for (JsonNode item : list) {
                out.add(json.convertValue(item, new TypeReference<Map<String, Object>>() {}));
            }
            if (numbered) {
                // a short (or empty) page is the last one
                url = list.size() < cfg.getPageSize() ? null : pageUrl(cfg.getFirstPage() + page + 1);
            } else {
                JsonNode next = cfg.getNext().isEmpty() ? null : HrMapper.path(body, cfg.getNext());
                url = next == null || next.isNull() || next.asText().isEmpty() ? null : withKey(url.resolve(next.asText()));
            }
        }
        return out;
    }

    private URI pageUrl(int page) {
        return withKey(UriComponentsBuilder.fromUriString(cfg.getUrl())
            .replaceQueryParam(cfg.getPageParam(), page)
            .replaceQueryParam(cfg.getPageSizeParam(), cfg.getPageSize())
            .build(true).toUri());
    }

    private URI withKey(URI u) {
        if (cfg.getApiKey().isEmpty()) return u;
        return UriComponentsBuilder.fromUri(u)
            .replaceQueryParam(cfg.getApiKeyParam(), UriUtils.encodeQueryParam(cfg.getApiKey(), StandardCharsets.UTF_8))
            .build(true).toUri();
    }

    private String mask(String msg) {
        if (msg == null) return "";
        if (cfg.getApiKey().isEmpty()) return msg;
        return msg.replace(cfg.getApiKey(), "****")
                  .replace(UriUtils.encodeQueryParam(cfg.getApiKey(), StandardCharsets.UTF_8), "****");
    }

    @Override
    public String describe() {
        return "REST " + cfg.getUrl();
    }
}
