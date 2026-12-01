package cn.cangling.ontology.metadata;

import cn.cangling.ontology.core.*;
import java.util.Objects;

public final class LinkTypeCompatibility {
    private LinkTypeCompatibility() {}
    public static void validate(LinkTypeVersion previous,LinkTypeVersion next){
        if(!Objects.equals(previous.sourceObjectTypeId(),next.sourceObjectTypeId())||!Objects.equals(previous.targetObjectTypeId(),next.targetObjectTypeId()))invalid("Link endpoint object types cannot change");
        if(next.sourceVersion()<previous.sourceVersion()||next.targetVersion()<previous.targetVersion())invalid("Link endpoint versions cannot move backwards");
        if(sourceMany(previous.cardinality())&&!sourceMany(next.cardinality())||targetMany(previous.cardinality())&&!targetMany(next.cardinality()))invalid("Link cardinality cannot be narrowed");
    }
    private static boolean sourceMany(LinkCardinality value){return value==LinkCardinality.ONE_TO_MANY||value==LinkCardinality.MANY_TO_MANY;}
    private static boolean targetMany(LinkCardinality value){return value==LinkCardinality.MANY_TO_ONE||value==LinkCardinality.MANY_TO_MANY;}
    private static void invalid(String message){throw new MetadataException(MetadataException.Kind.VALIDATION,message);}
}
