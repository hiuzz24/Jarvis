package dev.jarvis.agent.tools;

import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.ToolProtocol.Error;
import java.io.*;import java.nio.*;import java.nio.charset.*;import java.nio.file.*;import java.util.*;import java.util.function.BooleanSupplier;import java.util.zip.*;import javax.xml.stream.*;

/** Bounded read-only CSV/SpreadsheetML values. No Office automation, formula evaluation or extraction. */
final class TabularText {
    static final int MAX_ROWS=200,MAX_COLUMNS=26,MAX_CELL=256,MAX_EXPANDED=8*1024*1024,MAX_PART=2*1024*1024;
    private TabularText(){}
    static String read(Path file,String extension,int sheet,BooleanSupplier permit)throws IOException {
        WindowsTools.check(permit);if(sheet<1||sheet>8)throw new ToolFailure(Error.INVALID_ARGUMENTS);
        byte[] bytes;try(var channel=Files.newByteChannel(file,Set.of(StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS));var in=java.nio.channels.Channels.newInputStream(channel)){bytes=TextChunks.readBounded(in);}
        WindowsTools.check(permit);var out=WindowsTools.JSON.objectNode().put("format",extension.toUpperCase(Locale.ROOT)).put("sheet",sheet).put("cellValues","raw; formulas are never calculated");
        var rows=new Rows(out.putArray("rows"),permit);
        if(extension.equals("csv")){if(sheet!=1)throw new ToolFailure(Error.INVALID_ARGUMENTS);csv(bytes,rows);}else if(extension.equals("xlsx"))xlsx(bytes,sheet,rows);else throw new ToolFailure(Error.FILE_TYPE_BLOCKED);
        out.put("truncated",rows.truncated).put("formulasOmitted",rows.formulas).put("rowsScanned",rows.visitedRows).put("scanComplete",true);
        var sums=out.putObject("numericSummary");for(int i=0;i<MAX_COLUMNS;i++)if(rows.numeric[i]>0)sums.putObject(Character.toString('A'+i)).put("sum",rows.sums[i].toPlainString()).put("numericCells",rows.numeric[i]).put("nonNumericCells",rows.nonNumeric[i]);
        out.put("summaryScope","numeric cells in scanned rows only; no header/currency/date interpretation");WindowsTools.check(permit);return out.toString();
    }
    static final class Rows {
        final com.fasterxml.jackson.databind.node.ArrayNode rows;final BooleanSupplier permit;boolean truncated;int formulas;int chars;long visitedRows;
        final java.math.BigDecimal[] sums=new java.math.BigDecimal[MAX_COLUMNS];final long[] numeric=new long[MAX_COLUMNS],nonNumeric=new long[MAX_COLUMNS];
        Rows(com.fasterxml.jackson.databind.node.ArrayNode rows,BooleanSupplier permit){this.rows=rows;this.permit=permit;}
        void add(int number,Map<Integer,String> values){WindowsTools.check(permit);visitedRows++;
            for(var e:values.entrySet())if(e.getKey()>=0&&e.getKey()<MAX_COLUMNS){int i=e.getKey();String v=e.getValue().strip();if(v.matches("[-+]?[0-9]{1,100}(?:\\.[0-9]{1,30})?")){var n=new java.math.BigDecimal(v);sums[i]=sums[i]==null?n:sums[i].add(n);numeric[i]++;}else if(!v.isEmpty())nonNumeric[i]++;}
            if(rows.size()>=MAX_ROWS){truncated=true;return;}var row=WindowsTools.JSON.objectNode().put("row",number);var cells=row.putObject("cells");
            for(var e:values.entrySet()){if(e.getKey()<0||e.getKey()>=MAX_COLUMNS){truncated=true;continue;}String value=ToolCatalog.redact(e.getValue().replaceAll("[\\p{Cntrl}&&[^\\n\\t]]"," "));if(value.codePointCount(0,value.length())>MAX_CELL){value=value.substring(0,value.offsetByCodePoints(0,MAX_CELL));truncated=true;}cells.put(Character.toString('A'+e.getKey()),value);}
            int size=row.toString().length();if(chars+size>50000){truncated=true;return;}chars+=size;rows.add(row);
        }
    }
    static void csv(byte[] bytes,Rows rows)throws IOException {
        String s;try{s=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();}catch(CharacterCodingException invalid){throw new ToolFailure(Error.FILE_TYPE_BLOCKED);}
        if(s.startsWith("\uFEFF"))s=s.substring(1);if(s.indexOf('\0')>=0)throw new ToolFailure(Error.FILE_TYPE_BLOCKED);
        var values=new LinkedHashMap<Integer,String>();var cell=new StringBuilder();boolean quoted=false,closed=false,touched=false;int number=1,column=0;
        for(int i=0;i<s.length();i++){if((i&255)==0)WindowsTools.check(rows.permit);char c=s.charAt(i);touched=true;
            if(quoted){if(c=='"'){if(i+1<s.length()&&s.charAt(i+1)=='"'){cell.append('"');i++;}else{quoted=false;closed=true;}}else cell.append(c);continue;}
            if(c=='"'){if(cell.length()!=0||closed)throw new ToolFailure(Error.FILE_TYPE_BLOCKED);quoted=true;continue;}
            if(c==','||c=='\r'||c=='\n'){if(column<MAX_COLUMNS)values.put(column,cell.toString());else rows.truncated=true;column++;cell.setLength(0);closed=false;if(c!=','){rows.add(number++,values);values=new LinkedHashMap<>();column=0;touched=false;if(c=='\r'&&i+1<s.length()&&s.charAt(i+1)=='\n')i++;}continue;}
            if(closed)throw new ToolFailure(Error.FILE_TYPE_BLOCKED);cell.append(c);
        }
        if(quoted)throw new ToolFailure(Error.FILE_TYPE_BLOCKED);if(touched||!values.isEmpty()){if(column<MAX_COLUMNS)values.put(column,cell.toString());else rows.truncated=true;rows.add(number,values);}
    }
    private static void xlsx(byte[] bytes,int sheet,Rows rows)throws IOException {
        Map<String,byte[]> parts=new HashMap<>();int total=0,count=0;
        try(var zip=new ZipInputStream(new ByteArrayInputStream(bytes))){for(ZipEntry entry;(entry=zip.getNextEntry())!=null;){WindowsTools.check(rows.permit);String name=entry.getName();if(++count>256||name.startsWith("/")||name.contains("\\")||name.contains(":")||Arrays.asList(name.split("/")).contains("..")||parts.containsKey(name))throw new ToolFailure(Error.FILE_TYPE_BLOCKED);
                String lower=name.toLowerCase(Locale.ROOT);if(lower.contains("vbaproject")||lower.startsWith("xl/externallinks/")||lower.startsWith("xl/embeddings/"))throw new ToolFailure(Error.FILE_TYPE_BLOCKED);
                var buffer=new ByteArrayOutputStream();byte[] block=new byte[8192];int part=0;for(int size;(size=zip.read(block))!=-1;){WindowsTools.check(rows.permit);part+=size;total+=size;if(part>MAX_PART||total>MAX_EXPANDED)throw new ToolFailure(Error.RESPONSE_TOO_LARGE);buffer.write(block,0,size);}parts.put(name,buffer.toByteArray());}
        }catch(ZipException corrupt){throw new ToolFailure(Error.FILE_TYPE_BLOCKED);}
        if(!parts.containsKey("[Content_Types].xml")||!parts.containsKey("xl/workbook.xml")||!parts.containsKey("xl/_rels/workbook.xml.rels"))throw new ToolFailure(Error.FILE_TYPE_BLOCKED);
        try {
            for(var e:parts.entrySet())if(e.getKey().endsWith(".rels")||e.getKey().equals("[Content_Types].xml")){parse(e.getValue(),rows.permit,r->{if(r.getEventType()==XMLStreamConstants.START_ELEMENT){if("External".equalsIgnoreCase(r.getAttributeValue(null,"TargetMode")))throw new ToolFailure(Error.FILE_TYPE_BLOCKED);for(int i=0;i<r.getAttributeCount();i++)if(r.getAttributeValue(i).toLowerCase(Locale.ROOT).contains("macroenabled"))throw new ToolFailure(Error.FILE_TYPE_BLOCKED);}});}
            var ids=new ArrayList<String>();parse(parts.get("xl/workbook.xml"),rows.permit,r->{if(r.isStartElement()&&r.getLocalName().equals("sheet")){String id=null;for(int i=0;i<r.getAttributeCount();i++)if(r.getAttributeLocalName(i).equals("id"))id=r.getAttributeValue(i);if(id==null)throw new ToolFailure(Error.FILE_TYPE_BLOCKED);ids.add(id);}});
            if(sheet>ids.size())throw new ToolFailure(Error.INVALID_ARGUMENTS);String id=ids.get(sheet-1);var targets=new ArrayList<String>();parse(parts.get("xl/_rels/workbook.xml.rels"),rows.permit,r->{if(r.isStartElement()&&r.getLocalName().equals("Relationship")&&id.equals(r.getAttributeValue(null,"Id"))){String target=r.getAttributeValue(null,"Target");if(target==null)throw new ToolFailure(Error.FILE_TYPE_BLOCKED);String path=target.startsWith("/xl/")?target.substring(1):"xl/"+target;if(!path.matches("xl/worksheets/[A-Za-z0-9_-]+\\.xml"))throw new ToolFailure(Error.FILE_TYPE_BLOCKED);targets.add(path);}});
            if(targets.size()!=1||!parts.containsKey(targets.getFirst()))throw new ToolFailure(Error.FILE_TYPE_BLOCKED);
            var shared=new ArrayList<String>();if(parts.containsKey("xl/sharedStrings.xml")){var text=new StringBuilder();boolean[] in={false},capture={false};parse(parts.get("xl/sharedStrings.xml"),rows.permit,r->{if(r.isStartElement()){if(r.getLocalName().equals("si")){in[0]=true;text.setLength(0);}if(in[0]&&r.getLocalName().equals("t"))capture[0]=true;}else if(r.isCharacters()&&capture[0]){text.append(r.getText());if(text.length()>8192)throw new ToolFailure(Error.RESPONSE_TOO_LARGE);}else if(r.isEndElement()){if(r.getLocalName().equals("t"))capture[0]=false;if(r.getLocalName().equals("si")){if(shared.size()>=10000)throw new ToolFailure(Error.RESPONSE_TOO_LARGE);shared.add(text.toString());in[0]=false;}}});}
            worksheet(parts.get(targets.getFirst()),shared,rows);
        }catch(XMLStreamException invalid){throw new ToolFailure(Error.FILE_TYPE_BLOCKED);}
    }
    private static void worksheet(byte[] xml,List<String> shared,Rows rows)throws XMLStreamException {
        var values=new LinkedHashMap<Integer,String>();var text=new StringBuilder();int[] row={0},column={0},lastRow={0};boolean[] cell={false},capture={false},formula={false};String[] type={""};
        parse(xml,rows.permit,r->{if(r.isStartElement()){switch(r.getLocalName()){
            case "row"->{String n=r.getAttributeValue(null,"r");try{row[0]=n==null?lastRow[0]+1:Integer.parseInt(n);}catch(NumberFormatException invalid){throw new ToolFailure(Error.FILE_TYPE_BLOCKED);}if(row[0]<=lastRow[0]||row[0]>1048576)throw new ToolFailure(Error.FILE_TYPE_BLOCKED);lastRow[0]=row[0];values.clear();column[0]=0;}
            case "c"->{if(row[0]<1||cell[0])throw new ToolFailure(Error.FILE_TYPE_BLOCKED);cell[0]=true;formula[0]=false;text.setLength(0);type[0]=Objects.toString(r.getAttributeValue(null,"t"),"");String ref=r.getAttributeValue(null,"r");if(ref!=null){if(!ref.matches("[A-Z]{1,3}"+row[0]))throw new ToolFailure(Error.FILE_TYPE_BLOCKED);int c=0;for(char ch:ref.replaceAll("[0-9]","").toCharArray())c=c*26+ch-'A'+1;column[0]=c-1;}}
            case "f"->{if(cell[0])formula[0]=true;}
            case "v","t"->{if(cell[0])capture[0]=true;}
        }}else if(r.isCharacters()&&capture[0]){text.append(r.getText());if(text.length()>8192)throw new ToolFailure(Error.RESPONSE_TOO_LARGE);}else if(r.isEndElement()){switch(r.getLocalName()){
            case "v","t"->capture[0]=false;
            case "c"->{String value=text.toString();if(formula[0]){value="[FORMULA_OMITTED]";rows.formulas++;}else if(type[0].equals("s")){int index;try{index=Integer.parseInt(value);}catch(NumberFormatException invalid){throw new ToolFailure(Error.FILE_TYPE_BLOCKED);}if(index<0||index>=shared.size())throw new ToolFailure(Error.FILE_TYPE_BLOCKED);value=shared.get(index);}else if(type[0].equals("b")){if(!Set.of("0","1").contains(value))throw new ToolFailure(Error.FILE_TYPE_BLOCKED);value=value.equals("1")?"TRUE":"FALSE";}if(column[0]<MAX_COLUMNS){if(values.put(column[0],value)!=null)throw new ToolFailure(Error.FILE_TYPE_BLOCKED);}else rows.truncated=true;column[0]++;cell[0]=false;}
            case "row"->rows.add(row[0],values);
        }}});
    }
    @FunctionalInterface private interface XmlEvent {void read(XMLStreamReader reader)throws XMLStreamException;}
    private static void parse(byte[] bytes,BooleanSupplier permit,XmlEvent event)throws XMLStreamException {
        var f=XMLInputFactory.newFactory();f.setProperty(XMLInputFactory.SUPPORT_DTD,false);f.setProperty("javax.xml.stream.isSupportingExternalEntities",false);f.setXMLResolver((a,b,c,d)->{throw new XMLStreamException("External entity blocked");});var r=f.createXMLStreamReader(new ByteArrayInputStream(bytes));int depth=0,events=0;try{while(r.hasNext()){int type=r.next();if((++events&127)==0)WindowsTools.check(permit);if(events>200000)throw new ToolFailure(Error.RESPONSE_TOO_LARGE);if(type==XMLStreamConstants.DTD||type==XMLStreamConstants.ENTITY_REFERENCE)throw new ToolFailure(Error.FILE_TYPE_BLOCKED);if(type==XMLStreamConstants.START_ELEMENT&&++depth>64)throw new ToolFailure(Error.RESPONSE_TOO_LARGE);if(type==XMLStreamConstants.END_ELEMENT)depth--;event.read(r);}}finally{r.close();}
    }
}
