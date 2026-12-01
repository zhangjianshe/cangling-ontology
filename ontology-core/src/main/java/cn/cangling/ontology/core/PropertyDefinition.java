package cn.cangling.ontology.core;

import java.util.*;

/** Versioned scalar metadata; absent constraints and defaults preserve legacy behavior. */
public record PropertyDefinition(String apiName,String displayName,PropertyType type,boolean required,List<EnumOption> enumValues,Integer maxLength,NumericRange numericRange,DefaultValue defaultValue) {
    public record DefaultValue(String value) {}
    public record NumericRange(String minimum,String maximum,Boolean minimumInclusive,Boolean maximumInclusive) {
        public NumericRange {minimumInclusive=minimumInclusive==null?true:minimumInclusive;maximumInclusive=maximumInclusive==null?true:maximumInclusive;}
    }
    public record EnumOption(String value,String label) {}
    public PropertyDefinition {
        enumValues=enumValues==null?List.of():Collections.unmodifiableList(new ArrayList<>(enumValues));
    }
    public PropertyDefinition(String apiName,String displayName,PropertyType type,boolean required){this(apiName,displayName,type,required,List.of(),null,null,null);}
    public PropertyDefinition(String apiName,String displayName,PropertyType type,boolean required,List<EnumOption> enumValues){this(apiName,displayName,type,required,enumValues,null,null,null);}
    public PropertyDefinition(String apiName,String displayName,PropertyType type,boolean required,List<EnumOption> enumValues,Integer maxLength){this(apiName,displayName,type,required,enumValues,maxLength,null,null);}
    public PropertyDefinition(String apiName,String displayName,PropertyType type,boolean required,List<EnumOption> enumValues,Integer maxLength,NumericRange numericRange){this(apiName,displayName,type,required,enumValues,maxLength,numericRange,null);}
}
