package com.sivavaka.solr.plugins;

import org.apache.solr.common.util.NamedList;
import org.apache.solr.request.SolrQueryRequest;
import org.apache.solr.response.SolrQueryResponse;
import org.apache.solr.update.processor.UpdateRequestProcessor;
import org.apache.solr.update.processor.UpdateRequestProcessorFactory;

import java.util.HashMap;
import java.util.Map;

public class OllamaProcessorFactory extends UpdateRequestProcessorFactory {
    private String ollamaUrl;
    private String model;
    private final Map<String, String> fieldMappings = new HashMap<>();

    @Override
    public void init(NamedList args) {
        this.ollamaUrl = (String) args.get("ollamaUrl");
        this.model = (String) args.get("model");

        // Parse the <lst name="mappings"> from solrconfig.xml
        NamedList<?> mappings = (NamedList<?>) args.get("mappings");
        if (mappings != null) {
            for (Map.Entry<String, ?> entry : mappings) {
                fieldMappings.put(entry.getKey(), entry.getValue().toString());
            }
        }
    }

    @Override
    public UpdateRequestProcessor getInstance(SolrQueryRequest req,
                                              SolrQueryResponse rsp,
                                              UpdateRequestProcessor next) {
        OllamaEmbeddingService service = new OllamaEmbeddingService(ollamaUrl, model);
        return new OllamaProcessor(service, fieldMappings, next);
    }
}