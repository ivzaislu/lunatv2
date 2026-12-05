package app.lunatv.player.recording;
import java.io.*;
import java.nio.file.Files;
import java.util.UUID;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;
public class DvrFilesTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    public static byte[] packets(int count){byte[] b=new byte[count*188];for(int i=0;i<b.length;i+=188){b[i]=0x47;b[i+3]=0x10;}return b;}
    @Test public void publishesOnlyWholeTransportAndNeverOverwritesPartial()throws Exception{
        File root=temp.newFolder();String id=UUID.randomUUID().toString();DvrFiles files=new DvrFiles(root,()->752,()->0);
        try(DvrFiles.Session session=files.lock()){
            DvrFiles.Session.Writer output=session.begin(id);output.append(packets(2),0,376);assertTrue(new File(root,id+".part").isFile());assertFalse(new File(root,id+".ts").exists());
            output.publish();assertEquals(376,new File(root,id+".ts").length());output.unpublish();assertTrue(new File(root,id+".part").exists());
            assertThrows(IOException.class,()->output.append(packets(1),0,188));
        }
        try(DvrFiles.Session session=files.lock()){assertEquals(376,session.bytes(id));assertThrows(IOException.class,()->session.begin(id));}
        assertEquals(376,new File(root,id+".part").length());
    }
    @Test public void countsOldAndUnknownFilesAndHonoursDiskReserve()throws Exception{
        File root=temp.newFolder();Files.write(new File(root,"keep.txt").toPath(),new byte[200]);DvrFiles files=new DvrFiles(root,()->575,()->0);
        try(DvrFiles.Session session=files.lock()){DvrFiles.Session.Writer output=session.begin(UUID.randomUUID().toString());assertThrows(DvrFiles.StorageFailure.class,()->output.append(packets(2),0,376));}
        assertEquals(200,new File(root,"keep.txt").length());
        try(DvrFiles.Session session=new DvrFiles(root,()->10000,()->Long.MAX_VALUE).lock()){
            DvrFiles.Session.Writer output=session.begin(UUID.randomUUID().toString());assertThrows(DvrFiles.StorageFailure.class,()->output.append(packets(2),0,376));
        }
    }
    @Test public void exclusiveWriterLockAndPathValidationPreventForeignWrites()throws Exception{
        File root=temp.newFolder();DvrFiles files=new DvrFiles(root,()->10000,()->0);
        try(DvrFiles.Session session=files.lock()){assertThrows(DvrFiles.Busy.class,files::lock);assertThrows(IOException.class,()->session.begin("../foreign"));}
        File outside=temp.newFile();File link=new File(root,UUID.randomUUID()+".ts");
        try{Files.createSymbolicLink(link.toPath(),outside.toPath());}catch(UnsupportedOperationException|IOException denied){Assume.assumeNoException(denied);return;}
        assertThrows(IOException.class,files::lock);assertTrue(outside.exists());
    }
    @Test public void rejectsScramblingMalformedHeadersAndNonPacketPayload(){
        byte[] scrambled=packets(2);scrambled[3]=(byte)0x90;assertThrows(TransportPackets.Unsupported.class,()->TransportPackets.validate(scrambled,0,376));
        byte[] malformed=packets(2);malformed[3]=0;assertThrows(TransportPackets.Unsupported.class,()->TransportPackets.validate(malformed,0,376));
        assertThrows(TransportPackets.Unsupported.class,()->TransportPackets.validate(packets(2),0,375));
    }
    @Test public void closingPartialFileDoesNotGrantPermissionToPublish()throws Exception{
        File root=temp.newFolder();String id=UUID.randomUUID().toString();
        try(DvrFiles.Session session=new DvrFiles(root,()->10000,()->0).lock()){
            DvrFiles.Session.Writer output=session.begin(id);output.append(packets(2),0,376);output.close();assertThrows(IOException.class,output::publish);
            assertFalse(new File(root,id+".ts").exists());assertEquals(376,new File(root,id+".part").length());
        }
    }

    @Test public void quotaFailurePermanentlyPreventsPublishingPreviouslyWrittenTail()throws Exception{
        File root=temp.newFolder();String id=UUID.randomUUID().toString();
        java.util.concurrent.atomic.AtomicLong quota=new java.util.concurrent.atomic.AtomicLong(376);
        try(DvrFiles.Session session=new DvrFiles(root,quota::get,()->0).lock()){
            DvrFiles.Session.Writer output=session.begin(id);output.append(packets(2),0,376);
            assertThrows(DvrFiles.StorageFailure.class,()->output.append(packets(1),0,188));
            quota.set(10000);assertThrows(IOException.class,()->output.append(packets(1),0,188));
            assertThrows(IOException.class,output::publish);
            assertFalse(new File(root,id+".ts").exists());assertEquals(376,session.bytes(id));
        }
    }
    @Test public void invalidTransportAfterValidPacketsCannotPublishTail()throws Exception{
        File root=temp.newFolder();String id=UUID.randomUUID().toString();
        try(DvrFiles.Session session=new DvrFiles(root,()->10000,()->0).lock()){
            DvrFiles.Session.Writer output=session.begin(id);output.append(packets(2),0,376);
            assertThrows(TransportPackets.Unsupported.class,()->output.append(new byte[188],0,188));
            assertThrows(IOException.class,output::publish);
            assertFalse(new File(root,id+".ts").exists());assertEquals(376,session.bytes(id));
        }
    }
    @Test public void fileWriteFailurePreventsAnySubsequentPublication()throws Exception{
        File root=temp.newFolder();String id=UUID.randomUUID().toString();
        try(DvrFiles.Session session=new DvrFiles(root,()->10000,()->0).lock()){
            DvrFiles.Session.Writer output=session.begin(id);output.append(packets(2),0,376);
            java.lang.reflect.Field field=output.getClass().getDeclaredField("output");field.setAccessible(true);
            ((FileOutputStream)field.get(output)).close();
            assertThrows(IOException.class,()->output.append(packets(1),0,188));
            assertThrows(IOException.class,output::publish);
            assertFalse(new File(root,id+".ts").exists());assertEquals(376,session.bytes(id));
        }
    }
    @Test public void truncatedStagingFileIsNotRenamedToReadyRecording()throws Exception{
        File root=temp.newFolder();String id=UUID.randomUUID().toString();
        try(DvrFiles.Session session=new DvrFiles(root,()->10000,()->0).lock()){
            DvrFiles.Session.Writer output=session.begin(id);output.append(packets(2),0,376);
            try(RandomAccessFile partial=new RandomAccessFile(new File(root,id+".part"),"rw")){partial.setLength(188);}
            assertThrows(IOException.class,output::publish);assertThrows(IOException.class,output::publish);
            assertFalse(new File(root,id+".ts").exists());assertEquals(188,session.bytes(id));
        }
    }
}
