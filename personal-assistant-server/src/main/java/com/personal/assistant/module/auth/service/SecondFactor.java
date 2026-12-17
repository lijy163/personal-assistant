package com.personal.assistant.module.auth.service;

import com.personal.assistant.common.exception.*;
import com.personal.assistant.module.reminder.service.SecretCryptoService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.security.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;

@Service
public class SecondFactor {
    private final JdbcTemplate db;
    private final SecretCryptoService crypto;
    private final PasswordEncoder passwords;
    private static final SecureRandom RANDOM=new SecureRandom();
    public SecondFactor(JdbcTemplate db,SecretCryptoService crypto,PasswordEncoder passwords){
        this.db=db;this.crypto=crypto;this.passwords=passwords;
    }
    static String base32(byte[] bytes){
        StringBuilder text=new StringBuilder();
        int bits=0,acc=0;
        for(byte b:bytes){
            acc=(acc<<8)|(b&255);bits+=8;
            while(bits>=5){bits-=5;text.append("ABCDEFGHIJKLMNOPQRSTUVWXYZ234567".charAt((acc>>>bits)&31));}
        }
        return text.toString();
    }
    static String otp(byte[] seed,long step){
        try{
            Mac mac=Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(seed,"HmacSHA1"));
            byte[] hash=mac.doFinal(ByteBuffer.allocate(8).putLong(step).array());
            int value=ByteBuffer.wrap(hash,hash[19]&15,4).getInt()&0x7fffffff;
            return String.format(Locale.ROOT,"%06d",value%1000000);
        }catch(GeneralSecurityException ex){throw new IllegalStateException(ex);}
    }
    private LocalDateTime now(){return LocalDateTime.now(ZoneId.of("Asia/Shanghai"));}
    private BusinessException bad(){return new BusinessException(ErrorCode.VALIDATION_ERROR,"密码、动态码无效或请求过于频繁");}
    private void password(long uid,String input){
        String hash=db.queryForObject("select password_hash from user_account where id=? and enabled for update",String.class,uid);
        if(input==null||!passwords.matches(input,hash))throw bad();
    }
    public boolean enabled(long uid){
        return Boolean.TRUE.equals(db.queryForObject("select exists(select 1 from account_factor where user_id=? and enabled)",Boolean.class,uid));
    }
    @Transactional
    public Map<String,String> begin(long uid,String input){
        password(uid,input);
        if(enabled(uid))throw bad();
        byte[] seed=new byte[20],rescue=new byte[16];RANDOM.nextBytes(seed);RANDOM.nextBytes(rescue);
        String recovery=HexFormat.of().formatHex(rescue);
        db.update("""
            insert into account_factor(user_id,secret,recovery_hash,expires_at) values(?,?,?,?)
            on conflict(user_id) do update set secret=excluded.secret,recovery_hash=excluded.recovery_hash,
              expires_at=excluded.expires_at,failures=0,blocked_until=null where not account_factor.enabled
            """,uid,crypto.encrypt(Base64.getEncoder().encodeToString(seed)),passwords.encode(recovery),now().plusMinutes(10));
        return Map.of("secret",base32(seed),"recovery",recovery);
    }
    public boolean login(long uid,String code){
        if(!enabled(uid))return true;
        if(!verify(uid,code,false))return false;
        if(code.length()==32){
            db.update("delete from account_factor where user_id=?",uid);
            db.update("update user_account set auth_version=auth_version+1 where id=?",uid);
        }
        return true;
    }
    @Transactional(noRollbackFor=BusinessException.class)
    public void change(long uid,String input,String code,boolean activate){
        password(uid,input);
        if(activate==enabled(uid)||!verify(uid,code,activate))throw bad();
        if(activate)db.update("update account_factor set enabled=true where user_id=?",uid);
        else db.update("delete from account_factor where user_id=?",uid);
        db.update("update user_account set auth_version=auth_version+1 where id=?",uid);
    }
    private boolean verify(long uid,String code,boolean setup){
        var rows=db.queryForList("select * from account_factor where user_id=? for update",uid);
        if(rows.isEmpty()||code==null)return false;
        var row=rows.get(0);
        var at=now();
        if(setup&&((java.sql.Timestamp)row.get("expires_at")).toLocalDateTime().isBefore(at))return false;
        if(row.get("blocked_until") instanceof java.sql.Timestamp until&&until.toLocalDateTime().isAfter(at))return false;
        if(!setup&&code.matches("[a-f0-9]{32}")&&!row.get("recovery_hash").equals("")&&passwords.matches(code,(String)row.get("recovery_hash"))){
            db.update("update account_factor set recovery_hash='',failures=0 where user_id=?",uid);
            return true;
        }
        long step=Instant.now().getEpochSecond()/30;
        byte[] seed=Base64.getDecoder().decode(crypto.decrypt((String)row.get("secret")));
        for(long i=step-1;i<=step+1;i++){
            if(i>(long)row.get("last_step")&&MessageDigest.isEqual(otp(seed,i).getBytes(StandardCharsets.US_ASCII),code.getBytes(StandardCharsets.US_ASCII))){
                db.update("update account_factor set last_step=?,failures=0,blocked_until=null where user_id=?",i,uid);
                return true;
            }
        }
        db.update("update account_factor set failures=failures+1,blocked_until=case when failures>=4 then ? end where user_id=?",at.plusMinutes(5),uid);
        return false;
    }
}
