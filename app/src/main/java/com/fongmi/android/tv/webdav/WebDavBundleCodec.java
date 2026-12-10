package com.fongmi.android.tv.webdav;

import java.io.*;
import java.util.*;
import java.util.zip.*;

final class WebDavBundleCodec {
    private WebDavBundleCodec() {}
    static final long MAX_PACKAGE_BYTES = WebDavProtocolState.MAX_CAPTURE + (long) WebDavProtocolState.MAX_ITEMS * 192L + 1024L * 1024L;
    static void pack(SortedMap<String,File> members, File zipTarget, WebDavCrypto.Check check) throws IOException {
        if(members==null||members.size()>WebDavProtocolState.MAX_ITEMS)throw WebDavProtocolState.invalid();
        Set<String> seen=new HashSet<>();
        try (ZipOutputStream out = new ZipOutputStream(new BufferedOutputStream(
                new BoundedOutputStream(new FileOutputStream(zipTarget), MAX_PACKAGE_BYTES)))) {
            long totalBytes = 0;
            byte[] buffer = new byte[32 * 1024];
            for (Map.Entry<String, File> member : new TreeMap<>(members).entrySet()) {
                check.run();
                String id = member.getKey();
                File source = member.getValue();
                if (!WebDavProtocolState.isId(id) || !seen.add(id) || source == null || !source.isFile()
                        || source.length() > WebDavProtocolState.MAX_FILE || source.length() > WebDavProtocolState.MAX_CAPTURE - totalBytes)
                    throw WebDavProtocolState.invalid();
                ZipEntry entry = new ZipEntry(id + ".bin");
                entry.setTime(0);
                out.putNextEntry(entry);
                long entryBytes = 0;
                try (InputStream in = new BufferedInputStream(new FileInputStream(source))) {
                    int n;
                    while ((n = in.read(buffer)) != -1) {
                        check.run();
                        entryBytes += n;
                        if (entryBytes > WebDavProtocolState.MAX_FILE || entryBytes > WebDavProtocolState.MAX_CAPTURE - totalBytes)
                            throw WebDavProtocolState.invalid();
                        out.write(buffer, 0, n);
                    }
                }
                totalBytes += entryBytes;
                out.closeEntry();
            }
        }
    }
    static SortedMap<String,File> unpack(File zip, Set<String> expectedVersionIds, File trustedOutputDir, long maxEntryBytes, long maxTotalBytes, WebDavCrypto.Check check) throws IOException {
        if(zip==null||expectedVersionIds==null||trustedOutputDir==null||!trustedOutputDir.isDirectory()||maxEntryBytes<0||maxTotalBytes<0||expectedVersionIds.size()>WebDavProtocolState.MAX_ITEMS)throw WebDavProtocolState.invalid();
        Set<String> expected=new HashSet<>();for(String id:expectedVersionIds)if(!WebDavProtocolState.isId(id)||!expected.add(id))throw WebDavProtocolState.invalid();
        rejectSymlinkMembers(zip);
        SortedMap<String,File> result=new TreeMap<>();Set<String> observed=new HashSet<>();List<File> created=new ArrayList<>();long total=0;byte[] buffer=new byte[32*1024];
        try(ZipFile archive=new ZipFile(zip)) {
            Enumeration<? extends ZipEntry> entries=archive.entries();int count=0;
            while(entries.hasMoreElements()) {
                check.run();ZipEntry entry=entries.nextElement();if(++count>WebDavProtocolState.MAX_ITEMS||count>expected.size()||entry.isDirectory())throw WebDavProtocolState.invalid();
                String name=entry.getName();if(name==null||name.indexOf('\\')>=0||name.startsWith("/")||name.startsWith("\\")||name.matches("^[A-Za-z]:.*")||name.contains("..")||!name.endsWith(".bin"))throw WebDavProtocolState.invalid();
                String id=name.substring(0,name.length()-4);if(!WebDavProtocolState.isId(id)||!name.equals(id+".bin")||!expected.contains(id)||!observed.add(id))throw WebDavProtocolState.invalid();
                File target=new File(trustedOutputDir,id+".bin");if(!target.getCanonicalFile().getParentFile().equals(trustedOutputDir.getCanonicalFile())||target.exists())throw WebDavProtocolState.invalid();
                long entryBytes=0;java.util.zip.CRC32 crc=new java.util.zip.CRC32();created.add(target);
                try(InputStream in=new BufferedInputStream(archive.getInputStream(entry));OutputStream out=new BufferedOutputStream(new FileOutputStream(target))) {
                    int n;while((n=in.read(buffer))!=-1){check.run();if(n>maxEntryBytes-entryBytes||n>maxTotalBytes-total)throw WebDavProtocolState.invalid();entryBytes+=n;total+=n;crc.update(buffer,0,n);out.write(buffer,0,n);}
                }
                if(entry.getSize()>=0&&entry.getSize()!=entryBytes||entry.getCrc()>=0&&entry.getCrc()!=crc.getValue())throw WebDavProtocolState.invalid();result.put(id,target);
            }
            if(count!=expected.size()||!observed.equals(expected))throw WebDavProtocolState.invalid();
            return result;
        } catch(IOException|RuntimeException failure) { for(File file:created)if(file.exists())file.delete();if(failure instanceof IOException)throw (IOException)failure;throw WebDavProtocolState.invalid(); }
    }
    private static final class BoundedOutputStream extends FilterOutputStream {
        private long remaining;
        BoundedOutputStream(OutputStream out, long limit) { super(out); remaining = limit; }
        @Override public void write(int value) throws IOException {
            if (remaining == 0) throw WebDavProtocolState.invalid();
            out.write(value); remaining--;
        }
        @Override public void write(byte[] bytes, int offset, int length) throws IOException {
            if (length < 0 || length > remaining) throw WebDavProtocolState.invalid();
            out.write(bytes, offset, length); remaining -= length;
        }
    }

    private static void rejectSymlinkMembers(File zip) throws IOException {
        try(RandomAccessFile f=new RandomAccessFile(zip,"r")) {
            long length=f.length(), start=Math.max(0,length-65557);int eocd=-1;
            for(long p=length-22;p>=start;p--){f.seek(p);if(f.readInt()==0x504b0506){eocd=(int)p;break;}}
            if(eocd<0)throw WebDavProtocolState.invalid();f.seek(eocd+8);int diskEntries=readLeShort(f),totalEntries=readLeShort(f);if(diskEntries!=totalEntries||totalEntries>WebDavProtocolState.MAX_ITEMS)throw WebDavProtocolState.invalid();readLeInt(f);long offset=readLeInt(f)&0xffffffffL;if(totalEntries==0xffff||offset==0xffffffffL)throw WebDavProtocolState.invalid();
            f.seek(offset);for(int i=0;i<totalEntries;i++){if(readLeInt(f)!=0x02014b50)throw WebDavProtocolState.invalid();int madeBy=readLeShort(f);f.seek(f.getFilePointer()+22);int name=readLeShort(f),extra=readLeShort(f),comment=readLeShort(f);f.seek(f.getFilePointer()+4);long attrs=readLeInt(f)&0xffffffffL;int unixMode=(int)(attrs>>>16);if(((madeBy>>>8)==3)&&((unixMode&0170000)==0120000))throw WebDavProtocolState.invalid();f.seek(f.getFilePointer()+4+name+extra+comment);}
        }
    }
    private static int readLeShort(RandomAccessFile f)throws IOException{return f.readUnsignedByte()|(f.readUnsignedByte()<<8);}
    private static int readLeInt(RandomAccessFile f)throws IOException{return readLeShort(f)|(readLeShort(f)<<16);}
}
