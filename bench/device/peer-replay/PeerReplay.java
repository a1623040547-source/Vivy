package app.vivy.android;

import android.app.Instrumentation;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.io.*;
import java.net.*;
import java.security.*;
import java.security.spec.*;
import java.util.Base64;
import org.json.*;

/** Two disposable Android instances. Only an app-private synthetic counter can change.
 * The runner supplies the approved peer keys out of band. This does not implement discovery. */
public final class PeerReplay extends Instrumentation {
    static final String APP="dev.vivy.peerfixture", ALIAS="local", GRANT="approved";
    static final InetSocketAddress LINK=new InetSocketAddress("127.0.0.1",41100);
    Bundle input;
    SharedPreferences prefs;
    KeyStore store;
    String self;
    @Override public void onCreate(Bundle b) { input=b; start(); }
    @Override public void onStart() {
        Bundle out=new Bundle();
        try {
            prefs=getTargetContext().getSharedPreferences("fixture",0);
            store=KeyStore.getInstance("AndroidKeyStore");
            store.load(null);
            if(!store.containsAlias(ALIAS)) {
                KeyPairGenerator g=KeyPairGenerator.getInstance("EC","AndroidKeyStore");
                g.initialize(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_SIGN)
                    .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256).build());
                g.generateKeyPair();
            }
            self=encode(store.getCertificate(ALIAS).getPublicKey().getEncoded());
            out.putString("result",run(input.getString("mode","")));
            finish(0,out);
        } catch(Exception e) {
            out.putString("error",e.getClass().getSimpleName());
            finish(1,out);
        }
    }

    static String encode(byte[] b) {return Base64.getUrlEncoder().withoutPadding().encodeToString(b);}
    static PublicKey key(String pin)throws Exception {
        return KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(Base64.getUrlDecoder().decode(pin)));
    }
    String sign(String value)throws Exception {
        Signature s=Signature.getInstance("SHA256withECDSA");
        s.initSign((PrivateKey)store.getKey(ALIAS,null));
        s.update(value.getBytes("UTF-8"));
        return encode(s.sign());
    }
    boolean verified(String pin,String value,String proof)throws Exception {
        Signature s=Signature.getInstance("SHA256withECDSA");
        s.initVerify(key(pin));s.update(value.getBytes("UTF-8"));
        return s.verify(Base64.getUrlDecoder().decode(proof));
    }
    String run(String mode)throws Exception {
        if(mode.equals("id"))return self;
        if(mode.equals("count"))return Integer.toString(prefs.getInt("count",0));
        if(mode.equals("revoke"))return prefs.edit().remove(GRANT).commit()?"revoked":"error";
        if(mode.equals("approve")){
            String pin=input.getString("peer");
            key(pin);
            if(pin.equals(self))throw new IllegalArgumentException();
            return prefs.edit().putString(GRANT,pin).commit()?"approved":"error";
        }
        String peer=prefs.getString(GRANT,"");
        if(mode.equals("receive")||mode.equals("drop")){
            try(ServerSocket listener=new ServerSocket()){
                listener.setReuseAddress(true);listener.bind(LINK);listener.setSoTimeout(20000);
                Bundle ready=new Bundle();ready.putString("phase","listening");sendStatus(1,ready);
                try(Socket socket=listener.accept()){
                    socket.setSoTimeout(5000);
                    DataInputStream in=new DataInputStream(socket.getInputStream());
                    String body=in.readUTF(),proof=in.readUTF();
                    if(peer.isEmpty() || !verified(peer,body,proof))return "denied";
                    String result=accept(new JSONObject(body),peer);
                    if(mode.equals("drop"))return "dropped:"+result;
                    DataOutputStream out=new DataOutputStream(socket.getOutputStream());
                    out.writeUTF(result);out.writeUTF(sign("reply:"+body+":"+result));out.flush();
                    return result;
                }
            }
        }
        if(!mode.equals("send")||peer.isEmpty())return "denied";
        String body=new JSONObject().put("source",self).put("target",input.getString("target",peer))
            .put("task",input.getString("task")).put("project",input.getString("project"))
            .put("capability",input.getString("capability","fixture.increment")).toString();
        try(Socket socket=new Socket()){
            socket.connect(LINK,5000);socket.setSoTimeout(5000);
            DataOutputStream out=new DataOutputStream(socket.getOutputStream());
            out.writeUTF(body);out.writeUTF(sign(body));out.flush();
            DataInputStream in=new DataInputStream(socket.getInputStream());
            String result=in.readUTF();
            return verified(peer,"reply:"+body+":"+result,in.readUTF())?result:"wrong_peer";
        }catch(IOException lost){return "unconfirmed";}
    }

    String accept(JSONObject body,String peer)throws Exception {
        if(!body.getString("target").equals(self)||!body.getString("source").equals(peer))return "wrong_target";
        if(!body.getString("capability").equals("fixture.increment"))return "unsupported";
        String id=body.getString("task"),project=body.getString("project");
        if(!id.matches("[A-Za-z0-9_-]{8,48}")||!project.matches("[A-Za-z0-9_-]{1,24}"))return "invalid";
        String slot="receipt:"+peer+":"+id;
        String prior=prefs.getString(slot,null);
        if(prior!=null)return prior.startsWith(project+":")?prior:"scope_changed";

        // Exercise the host's real local grant checks with a synthetic control, never an accessibility service.
        DeviceControl gate=new DeviceControl(new JSONObject().put("state","active").put("remainingSeconds",60)
            .put("packages",new JSONArray().put(APP)).put("buttons",new JSONArray().put("record")).put("fields",new JSONArray()));
        JSONObject args=new JSONObject().put("id","fixture").put("requestId",id).put("pkg",APP);
        JSONObject observation=gate.request("device.observe",args);
        JSONObject node=new JSONObject().put("label","Record").put("node",0).put("bounds","0,0,80,48")
            .put("click",true).put("input",false).put("scroll",false);
        gate.receipt(observation,new JSONObject().put("id",id).put("state","observed")
            .put("revision","r1").put("nodes",new JSONArray().put(node)));
        JSONObject action=gate.request("device.act",args.put("gesture","click").put("revision","r1").put("node",0));
        if(!"click".equals(action.getString("op")))return "denied";
        int n=prefs.getInt("count",0)+1;
        String result=project+":"+id+":"+n;
        if(!prefs.edit().putString(slot,result).putInt("count",n).commit())return "unconfirmed";
        return result;
    }
}
