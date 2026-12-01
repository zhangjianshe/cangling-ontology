ALTER TABLE ontology_object_type_presentation DROP CONSTRAINT ontology_object_type_presentation_icon_check;
ALTER TABLE ontology_object_type_presentation ADD CONSTRAINT ontology_object_type_presentation_icon_check CHECK (icon IN ('diamond','pin','sensor','user','building','document','alert','task','layers','globe','leaf','tree','water','wind','recycle','solar','factory','fish'));
