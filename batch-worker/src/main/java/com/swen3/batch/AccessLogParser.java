package com.swen3.batch;

import java.io.IOException;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.SAXException;

class AccessLogParser {
    record Entry(String source, String id, String documentRef, OffsetDateTime at, String action) {}

    static List<Entry> read(Path file) throws IOException, SAXException {
        var factory = DocumentBuilderFactory.newInstance();
        Element root;
        try {
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            root = factory.newDocumentBuilder().parse(file.toFile()).getDocumentElement();
        } catch (ParserConfigurationException ex) {
            throw new IllegalStateException("Cannot configure the XML parser", ex);
        }
        if (!root.getTagName().equals("accessLog")) {
            throw new SAXException("Expected an accessLog root element");
        }
        String source = required(root, "source");
        var entries = new ArrayList<Entry>();
        for (Node node = root.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (!(node instanceof Element access)) continue;
            if (!access.getTagName().equals("access") || access.getElementsByTagName("*").getLength() != 0) {
                throw new SAXException("Expected an access element without child elements");
            }
            String id = required(access, "id");
            String ref = required(access, "documentRef");
            String action = required(access, "action");
            if (!action.equals("VIEW") && !action.equals("DOWNLOAD")) {
                throw new SAXException("Invalid action for event " + id);
            }
            try {
                entries.add(new Entry(source, id, ref, OffsetDateTime.parse(required(access, "at")), action));
            } catch (DateTimeParseException ex) {
                throw new SAXException("Invalid timestamp for event " + id, ex);
            }
        }
        if (entries.isEmpty()) throw new SAXException("The file contains no access events");
        return entries;
    }

    private static String required(Element element, String attribute) throws SAXException {
        String value = element.getAttribute(attribute).strip();
        if (value.isEmpty()) throw new SAXException("Missing " + attribute + " on " + element.getTagName());
        return value;
    }
}
