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
import org.springframework.web.client.RestTemplate;

/** REST mode: GET the employee list (optionally paged) from the HR / NAC API. */
public class RestHrSource implements HrSource {
    private final HrSyncProperties.Rest cfg;
    private final RestTemplate http;
    private final ObjectMapper json = new ObjectMapper();

    public RestHrSource(HrSyncProperties.Rest cfg) {
        if (cfg.getUrl() == null || cfg.getUrl().trim().isEmpty()) {
            throw new IllegalStateException("hr-sync.rest.url is required (the endpoint that lists all employees)");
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
        URI url = URI.create(cfg.getUrl());
        for (int page = 0; url != null; page++) {
            if (page >= cfg.getMaxPages()) {
                throw new IllegalStateException("HR API has more than " + cfg.getMaxPages() + " pages (hr-sync.rest.max-pages)");
            }
            // non-2xx throws (RestTemplate default) -> the run fails, nothing is changed
            ResponseEntity<String> res = http.exchange(url, HttpMethod.GET, new HttpEntity<Void>(h), String.class);
            JsonNode body = json.readTree(res.getBody() == null ? "" : res.getBody());
            JsonNode list = HrMapper.path(body, cfg.getRoot());
            if (list == null || !list.isArray()) {
                throw new IllegalStateException("HR API response has no list at \"" + (cfg.getRoot().isEmpty() ? "(top level)" : cfg.getRoot()) + "\"");
            }
            for (JsonNode item : list) {
                out.add(json.convertValue(item, new TypeReference<Map<String, Object>>() {}));
            }
            JsonNode next = cfg.getNext().isEmpty() ? null : HrMapper.path(body, cfg.getNext());
            url = next == null || next.isNull() || next.asText().isEmpty() ? null : url.resolve(next.asText());
        }
        return out;
    }

    @Override
    public String describe() {
        return "REST " + cfg.getUrl();
    }
}
