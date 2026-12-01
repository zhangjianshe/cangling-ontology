CREATE TABLE ontology_canvas_layout (
 ontology_id UUID PRIMARY KEY REFERENCES ontology_catalog(id) ON DELETE CASCADE,
 layout_json TEXT NOT NULL,
 revision BIGINT NOT NULL CHECK (revision > 0)
);
