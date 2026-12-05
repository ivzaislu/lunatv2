package app.lunatv.player.ui;

/** Only an outstanding system document request may deliver a result. No URI or password is retained. */
final class BackupPickerState {
    private int request;
    private static boolean valid(int code){return code>=1&&code<=10;}
    boolean begin(int code){
        if(request!=0||!valid(code))return false;
        request=code;return true;
    }
    boolean accept(int code){
        if(request==0||request!=code)return false;
        request=0;return true;
    }
    int saved(){return request;}
    void restore(int code){request=valid(code)?code:0;}
    boolean pending(){return request!=0;}
}
