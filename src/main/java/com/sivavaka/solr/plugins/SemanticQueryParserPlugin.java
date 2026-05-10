package com.sivavaka.solr.plugins;

import org.apache.solr.common.params.SolrParams;
import org.apache.solr.common.util.NamedList;
import org.apache.solr.request.SolrQueryRequest;
import org.apache.solr.search.QParser;
import org.apache.solr.search.QParserPlugin;
import org.apache.solr.search.SyntaxError;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.KnnFloatVectorQuery;

public class SemanticQueryParserPlugin extends QParserPlugin {

    // Class variables populated at startup
    private String ollamaUrl;
    private String model;
    private String defaultField = "name_vector"; // Ultimate safe fallback

    @Override
    public void init(NamedList args) {
        if (args != null) {
            if (args.get("ollamaUrl") != null) {
                ollamaUrl = args.get("ollamaUrl").toString();
            }
            if (args.get("model") != null) {
                model = args.get("model").toString();
            }
            // Dynamically load the target field from solrconfig.xml
            if (args.get("defaultField") != null) {
                defaultField = args.get("defaultField").toString();
            }
        }
    }

    @Override
    public QParser createParser(String qstr, SolrParams localParams, SolrParams params, SolrQueryRequest req) {
        return new QParser(qstr, localParams, params, req) {

            @Override
            public Query parse() throws SyntaxError {
                try {
                    // 1. Determine the target field
                    // Start with the dynamically loaded configuration default
                    String targetField = defaultField;

                    // Override if the user explicitly passes 'f=' in the query
                    if (localParams != null && localParams.get("f") != null) {
                        targetField = localParams.get("f");
                    } else if (params != null && params.get("f") != null) {
                        targetField = params.get("f");
                    }

                    // 2. Extract query text safely
                    String queryText = qstr;
                    if (localParams != null && localParams.get("v") != null) {
                        queryText = localParams.get("v");
                    }

                    if (queryText == null || queryText.trim().isEmpty()) {
                        throw new SyntaxError("Semantic search requires query text.");
                    }

                    // 3. Extract TopK
                    int topK = 10;
                    if (localParams != null) {
                        topK = localParams.getInt("topK", 10);
                    } else if (params != null) {
                        topK = params.getInt("topK", 10);
                    }

                    // 4. Call LLM (using the cached config variables)
                    OllamaEmbeddingService service = new OllamaEmbeddingService(ollamaUrl, model);
                    float[] vector = service.getEmbedding(queryText);

                    if (vector == null || vector.length == 0) {
                        throw new SyntaxError("Received empty vector from LLM.");
                    }

                    // 5. Return Native Lucene Query
                    return new KnnFloatVectorQuery(targetField, vector, topK);

                } catch (Exception e) {
                    throw new SyntaxError("Semantic search failed: " + e.getMessage(), e);
                }
            }
        };
    }
}