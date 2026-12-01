package cn.cangling.ontology.metadata;

import cn.cangling.ontology.core.*;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class LinkTypeCompatibilityTest {
    private final UUID source=UUID.randomUUID(),target=UUID.randomUUID(),link=UUID.randomUUID();
    private LinkTypeVersion version(LinkCardinality cardinality,UUID from,int fromVersion,UUID to,int toVersion){return new LinkTypeVersion(link,1,VersionStatus.DRAFT,1,"Link",null,from,fromVersion,to,toVersion,cardinality,Instant.now(),null);}
    @Test void validatesEveryDirectionalCardinalityTransition(){
        for(var before:LinkCardinality.values())for(var after:LinkCardinality.values()){
            boolean allowed=before==after||before==LinkCardinality.ONE_TO_ONE||after==LinkCardinality.MANY_TO_MANY;
            var previous=version(before,source,1,target,1);var next=version(after,source,1,target,1);
            if(allowed)assertDoesNotThrow(()->LinkTypeCompatibility.validate(previous,next));
            else assertTrue(assertThrows(MetadataException.class,()->LinkTypeCompatibility.validate(previous,next)).getMessage().contains("narrowed"));
        }
    }
    @Test void endpointVersionsMayAdvanceButCannotMoveBackwards(){
        var previous=version(LinkCardinality.MANY_TO_ONE,source,2,target,2);
        assertDoesNotThrow(()->LinkTypeCompatibility.validate(previous,version(LinkCardinality.MANY_TO_MANY,source,3,target,4)));
        assertTrue(assertThrows(MetadataException.class,()->LinkTypeCompatibility.validate(previous,version(LinkCardinality.MANY_TO_ONE,source,1,target,2))).getMessage().contains("backwards"));
        assertTrue(assertThrows(MetadataException.class,()->LinkTypeCompatibility.validate(previous,version(LinkCardinality.MANY_TO_ONE,source,2,target,1))).getMessage().contains("backwards"));
    }
    @Test void endpointIdentitiesAndDirectionCannotChange(){
        var previous=version(LinkCardinality.ONE_TO_ONE,source,1,target,1);
        assertTrue(assertThrows(MetadataException.class,()->LinkTypeCompatibility.validate(previous,version(LinkCardinality.ONE_TO_ONE,target,1,source,1))).getMessage().contains("cannot change"));
        assertTrue(assertThrows(MetadataException.class,()->LinkTypeCompatibility.validate(previous,version(LinkCardinality.MANY_TO_MANY,UUID.randomUUID(),1,target,1))).getMessage().contains("cannot change"));
    }
}
