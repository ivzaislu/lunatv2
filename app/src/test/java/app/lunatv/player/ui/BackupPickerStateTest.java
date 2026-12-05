package app.lunatv.player.ui;
import org.junit.Test;
import static org.junit.Assert.*;
public class BackupPickerStateTest {
    @Test public void acceptsOnlyOutstandingScopeAndOnlyOnce(){
        for(int code=1;code<=10;code++){
            BackupPickerState state=new BackupPickerState();assertFalse(state.accept(code));
            assertTrue(state.begin(code));assertTrue(state.pending());
            for(int other=1;other<=10;other++){assertFalse(state.begin(other));if(other!=code)assertFalse(state.accept(other));}
            assertTrue(state.accept(code));assertFalse(state.pending());assertFalse(state.accept(code));
        }
    }
    @Test public void restoreValidRequestButRejectInvalidSnapshot(){
        for(int code=1;code<=10;code++){
            BackupPickerState original=new BackupPickerState();assertTrue(original.begin(code));
            BackupPickerState recreated=new BackupPickerState();recreated.restore(original.saved());assertTrue(recreated.accept(code));
        }
        for(int invalid:new int[]{Integer.MIN_VALUE,-1,0,11,Integer.MAX_VALUE}){
            BackupPickerState state=new BackupPickerState();assertFalse(state.begin(invalid));state.restore(invalid);assertFalse(state.pending());assertFalse(state.accept(invalid));
        }
    }
}
