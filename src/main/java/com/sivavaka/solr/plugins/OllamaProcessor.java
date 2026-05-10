package com.sivavaka.solr.plugins;

import org.apache.solr.common.SolrInputDocument;
import org.apache.solr.update.AddUpdateCommand;
import org.apache.solr.update.processor.UpdateRequestProcessor;
import java.util.Map;

public class OllamaProcessor extends UpdateRequestProcessor {
    private final OllamaEmbeddingService service;
    private final Map<String, String> fieldMappings; // source -> vector

    public OllamaProcessor(OllamaEmbeddingService service, Map<String, String> fieldMappings, UpdateRequestProcessor next) {
        super(next);
        this.service = service;
        this.fieldMappings = fieldMappings;
    }

    @Override
    public void processAdd(AddUpdateCommand cmd) throws java.io.IOException {
        SolrInputDocument doc = cmd.getSolrInputDocument();
        for (Map.Entry<String, String> entry : fieldMappings.entrySet()) {
            String source = entry.getKey();
            String target = entry.getValue();
            Object value = doc.getFieldValue(source);

            if (value != null) {
                try {
                    float[] vector = service.getEmbedding(value.toString());
                    if (vector != null && vector.length > 0) {
                        // Convert float[] to List<Float>
                        // This is MANDATORY for SolrCloud distributed updates to prevent the [F@ hex error
                        java.util.List<Float> vectorList = new java.util.ArrayList<>(vector.length);
                        for (float f : vector) {
                            vectorList.add(f);
                        }

                        // Use setField to overwrite any previous placeholder
                        doc.setField(target, vectorList);
                        // System.out.println("Siva: Vectorized " + source + " -> " + target);
                    }
                } catch (Exception e) {
                    throw new java.io.IOException("Vectorization failed for field: " + source, e);
                }
            }
        }
        super.processAdd(cmd);
    }
}