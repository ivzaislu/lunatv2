package app.lunatv.player.data;
import android.content.Context;
/** Fast synthetic credentials for controller integration tests; production KDF is tested separately. */
public final class ParentalFixtures {
    private ParentalFixtures(){}
    public static ParentalService configured(Context app){android.content.SharedPreferences store=app.getSharedPreferences("controller-parental",Context.MODE_PRIVATE);store.edit().clear().commit();ParentalService service=new ParentalService(store,SecretCipherTest.testCipher(),(pin,salt)->PinHash.derive(pin,salt,2),()->0L);if(service.setPin(null,"1234".toCharArray(),"1234".toCharArray()).status!=ParentalService.Status.OK)throw new AssertionError();return service;}
}
