package cn.cangling.ontology.core;

import java.math.*;
import java.time.*;
import java.net.URI;

/** Defaults use exact textual scalar literals in metadata; instance values are typed. */
public final class PropertyDefaults {
    private PropertyDefaults() {}
    public static Object value(PropertyDefinition property) {
        if(property.defaultValue()==null)return null;
        String literal=property.defaultValue().value();
        if(literal==null)throw new IllegalArgumentException("Default value cannot be null");
        Object result;
        try {
            result=switch(property.type()) {
                case STRING,TEXT -> literal;
                case ATTACHMENT -> {var uri=new URI(literal);if(literal.length()>4000||!("https".equalsIgnoreCase(uri.getScheme())||"http".equalsIgnoreCase(uri.getScheme()))||uri.getHost()==null||uri.getRawUserInfo()!=null)throw new IllegalArgumentException();yield literal;}
                case BOOLEAN -> {if(!literal.equals("true")&&!literal.equals("false"))throw new IllegalArgumentException();yield Boolean.valueOf(literal);}
                case INTEGER -> {if(!literal.matches("[+-]?[0-9]+"))throw new IllegalArgumentException();yield Integer.valueOf(literal);}
                case LONG -> {if(!literal.matches("[+-]?[0-9]+"))throw new IllegalArgumentException();yield Long.valueOf(literal);}
                case DECIMAL -> {if(literal.length()>100||!literal.matches("[+-]?[0-9]+(?:\\.[0-9]+)?"))throw new IllegalArgumentException();yield new BigDecimal(literal);}
                case DATE -> {LocalDate.parse(literal);yield literal;}
                case TIMESTAMP -> {OffsetDateTime.parse(literal);yield literal;}
            };
        } catch(Exception error){throw new IllegalArgumentException("Default value does not match property type: "+property.apiName());}
        if(property.required()&&literal.isEmpty())throw new IllegalArgumentException("Required default value cannot be empty: "+property.apiName());
        if(property.type()==PropertyType.STRING){
            if(literal.length()>(property.maxLength()==null?4000:property.maxLength()))throw new IllegalArgumentException("Default value exceeds maximum length: "+property.apiName());
            if(!property.enumValues().isEmpty()&&property.enumValues().stream().noneMatch(option->option.value().equals(literal)))throw new IllegalArgumentException("Default value is outside enum: "+property.apiName());
        }
        if(result instanceof Number&&property.numericRange()!=null){
            var number=new BigDecimal(result.toString());var range=property.numericRange();
            if(range.minimum()!=null){int compare=number.compareTo(new BigDecimal(range.minimum()));if(compare<0||compare==0&&!range.minimumInclusive())throw new IllegalArgumentException("Default value is outside numeric range: "+property.apiName());}
            if(range.maximum()!=null){int compare=number.compareTo(new BigDecimal(range.maximum()));if(compare>0||compare==0&&!range.maximumInclusive())throw new IllegalArgumentException("Default value is outside numeric range: "+property.apiName());}
        }
        return result;
    }
}
