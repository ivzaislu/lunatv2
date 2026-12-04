package app.lunatv.player.playback;
import java.io.*;
import java.nio.file.Files;
import java.util.UUID;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;
public class TimeshiftStorageTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    @Test public void removesOnlyOwnedSegmentFilesAndPreservesUnknownEntries()throws Exception{
        File root=temp.newFolder();File own=new File(root,"session-"+UUID.randomUUID());assertTrue(own.mkdir());
        File partial=new File(own,"1.part"),segment=new File(own,"2.seg"),unknown=new File(own,"keep.txt");
        assertTrue(partial.createNewFile());assertTrue(segment.createNewFile());assertTrue(unknown.createNewFile());
        File other=new File(root,"other");assertTrue(other.mkdir());File foreign=new File(other,"1.seg");assertTrue(foreign.createNewFile());
        TimeshiftStorage.clearAbandoned(root);assertFalse(partial.exists());assertFalse(segment.exists());assertTrue(unknown.exists());assertTrue(foreign.exists());
        assertTrue(unknown.delete());TimeshiftStorage.clearAbandoned(root);assertFalse(own.exists());assertTrue(other.exists());
    }
    @Test public void rejectsSymlinkWithoutDeletingItsTarget()throws Exception{
        File root=temp.newFolder(),external=temp.newFolder();File sentinel=new File(external,"1.seg");assertTrue(sentinel.createNewFile());
        File link=new File(root,"session-"+UUID.randomUUID());
        try{Files.createSymbolicLink(link.toPath(),external.toPath());}catch(UnsupportedOperationException|IOException denied){Assume.assumeNoException(denied);return;}
        assertThrows(IOException.class,()->TimeshiftStorage.clearAbandoned(root));assertTrue(sentinel.exists());
    }
}
