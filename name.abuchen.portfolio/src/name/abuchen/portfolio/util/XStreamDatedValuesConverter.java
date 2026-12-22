package name.abuchen.portfolio.util;

import java.time.LocalDate;

import com.thoughtworks.xstream.converters.Converter;
import com.thoughtworks.xstream.converters.MarshallingContext;
import com.thoughtworks.xstream.converters.UnmarshallingContext;
import com.thoughtworks.xstream.io.HierarchicalStreamReader;
import com.thoughtworks.xstream.io.HierarchicalStreamWriter;
import com.thoughtworks.xstream.mapper.Mapper;

import name.abuchen.portfolio.model.DatedValues;

/**
 * Writes {@code <entry validFrom="2020-08-01"><int>5300</int></entry>} per
 * change.
 */
@SuppressWarnings("nls")
public class XStreamDatedValuesConverter implements Converter
{
    private static final String ENTRY = "entry";
    private static final String VALID_FROM = "validFrom";

    private final Mapper mapper;

    public XStreamDatedValuesConverter(Mapper mapper)
    {
        this.mapper = mapper;
    }

    @Override
    public boolean canConvert(@SuppressWarnings("rawtypes") Class type)
    {
        return DatedValues.class.equals(type);
    }

    @Override
    public void marshal(Object source, HierarchicalStreamWriter writer, MarshallingContext context)
    {
        for (var entry : ((DatedValues<?>) source).getEntries())
        {
            writer.startNode(ENTRY);
            writer.addAttribute(VALID_FROM, entry.validFrom().toString());

            var value = entry.value();
            writer.startNode(mapper.serializedClass(value.getClass()));
            context.convertAnother(value);
            writer.endNode();

            writer.endNode();
        }
    }

    @Override
    public Object unmarshal(HierarchicalStreamReader reader, UnmarshallingContext context)
    {
        var values = new DatedValues<Object>();

        while (reader.hasMoreChildren())
        {
            reader.moveDown();
            var validFrom = LocalDate.parse(reader.getAttribute(VALID_FROM));

            reader.moveDown();
            values.put(validFrom, context.convertAnother(values, mapper.realClass(reader.getNodeName())));
            reader.moveUp();

            reader.moveUp();
        }

        return values;
    }
}
