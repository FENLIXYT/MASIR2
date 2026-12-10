package app.masir;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.MotionEvent;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.view.inputmethod.EditorInfo;
import android.animation.ObjectAnimator;
import android.os.Handler;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;

import com.google.android.gms.auth.api.signin.GoogleSignIn;
import com.google.android.gms.auth.api.signin.GoogleSignInAccount;
import com.google.android.gms.auth.api.signin.GoogleSignInClient;
import com.google.android.gms.auth.api.signin.GoogleSignInOptions;
import com.google.android.gms.common.api.ApiException;
import com.google.android.gms.tasks.OnCompleteListener;
import com.google.android.gms.tasks.Task;
import com.google.firebase.auth.ActionCodeSettings;
import com.google.firebase.auth.AuthCredential;
import com.google.firebase.auth.AuthResult;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.GoogleAuthProvider;

/**
 * MASIR login: dark brand hero with the mascot, light bottom sheet with
 *   - "Continue with Google" (native Play Services account picker)
 *   - "Continue with email" (Firebase email link)
 * No WebView, no password form.
 */
public class LoginActivity extends Activity {
    private static final String TAG = "MasirAuth";

    /** WEB client id (client_type 3) -- required by requestIdToken(), NOT an Android client id. */
    static final String WEB_CLIENT_ID =
            "669511585620-sf1cm5q2uqdmgvs93lkl54qtibtqm1b8.apps.googleusercontent.com";

    private static final String LINK_DOMAIN = "masir-c8b3c.firebaseapp.com";
    private static final int RC_GOOGLE = 9001;
    private static final String PREF = "masir_login";
    private static final String KEY_EMAIL = "pending_email";

    // palette
    private static final int INK = 0xFF1C140F;
    private static final int CREAM = 0xFFFBF7F0;
    private static final int CORAL = 0xFFE8574A;
    private static final int MUTED = 0xFF7A6F66;
    private static final int LINE = 0xFFE6DDD0;

    private FirebaseAuth auth;
    private GoogleSignInClient googleClient;

    private Typeface fRegular, fMedium, fBold, fBlack;
    private LinearLayout modeMain, modeEmail;
    private View googleBtn, emailBtn, sendBtn;
    private EditText emailInput;
    private TextView status;
    private ProgressBar progress;
    private boolean emailMode = false;
    private ImageView dinoView;
    private TextView tagView;
    private LinearLayout sheetView;
    private ObjectAnimator bobAnim, tiltAnim;
    private final Handler handler = new Handler();
    private int tagIdx = 0;
    private final String[] TAGS = {
            "برنامه‌ریز هوشمند مطالعه",
            "قدم به قدم تا هدفت",
            "تکلیفی رو از یاد نمی‌بری",
            "برنامه‌هات روی حسابت می‌مونن"
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        auth = FirebaseAuth.getInstance();

        if (auth.getCurrentUser() != null) {   // valid session -> skip login
            goToApp();
            return;
        }

        GoogleSignInOptions gso = new GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
                .requestIdToken(WEB_CLIENT_ID)
                .requestEmail()
                .build();
        googleClient = GoogleSignIn.getClient(this, gso);

        fRegular = font("Vazirmatn-Regular.ttf");
        fMedium = font("Vazirmatn-Medium.ttf");
        fBold = font("Vazirmatn-Bold.ttf");
        fBlack = font("Vazirmatn-Black.ttf");

        // the app theme is white (splash hand-over); the login screen is dark at the top
        getWindow().setStatusBarColor(INK);
        {
            View sd = getWindow().getDecorView();
            sd.setSystemUiVisibility(sd.getSystemUiVisibility() & ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        }

        // bottom system bar matches the cream sheet
        getWindow().setNavigationBarColor(CREAM);
        if (Build.VERSION.SDK_INT >= 26) {
            View d = getWindow().getDecorView();
            d.setSystemUiVisibility(d.getSystemUiVisibility() | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }

        buildUi();
        handleEmailLink(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (auth.getCurrentUser() != null) { goToApp(); return; }
        handleEmailLink(intent);
    }

    @Override
    public void onBackPressed() {
        if (emailMode) { showEmailMode(false); return; }
        super.onBackPressed();
    }

    // ---------------- helpers ----------------
    private Typeface font(String file) {
        try { return Typeface.createFromAsset(getAssets(), "fonts/" + file); }
        catch (Exception e) { return Typeface.DEFAULT; }
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private GradientDrawable shape(int fill, int radiusPx, int strokeColor, int strokePx) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(radiusPx);
        if (strokePx > 0) g.setStroke(strokePx, strokeColor);
        return g;
    }

    private Drawable ripple(Drawable content, int rippleColor) {
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, null);
    }

    private TextView text(String s, float sp, int color, Typeface tf) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(tf);
        t.setIncludeFontPadding(false);
        return t;
    }

    private LinearLayout.LayoutParams lp(int w, int h, int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.topMargin = top;
        return p;
    }

    /** Rounded pill button with optional leading icon. */
    private LinearLayout pill(String label, int iconRes, int fill, int fg, int strokeColor, int rippleColor) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        row.setClickable(true);
        row.setFocusable(true);
        row.setBackground(ripple(shape(fill, dp(28), strokeColor, strokeColor == 0 ? 0 : dp(1)), rippleColor));
        if (iconRes != 0) {
            ImageView ic = new ImageView(this);
            ic.setImageResource(iconRes);
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(22), dp(22));
            ip.setMarginEnd(dp(10));
            row.addView(ic, ip);
        }
        TextView t = text(label, 16, fg, fMedium);
        t.setGravity(Gravity.CENTER);
        row.addView(t);
        return row;
    }

    // ---------------- UI ----------------
    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(INK);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);

        // ----- hero -----
        FrameLayout hero = new FrameLayout(this);
        hero.setMinimumHeight(dp(300));
        hero.addView(new TrailView(this), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout heroCol = new LinearLayout(this);
        heroCol.setOrientation(LinearLayout.VERTICAL);
        heroCol.setGravity(Gravity.CENTER);
        heroCol.setPadding(dp(24), dp(40), dp(24), dp(52));

        ImageView dino = new ImageView(this);
        dinoView = dino;
        dino.setImageResource(R.drawable.dino_red);
        dino.setScaleType(ImageView.ScaleType.FIT_CENTER);
        heroCol.addView(dino, new LinearLayout.LayoutParams(dp(130), dp(172)));

        TextView brand = text("مسیر", 42, Color.WHITE, fBlack);
        brand.setShadowLayer(22f, 0f, 4f, 0x80FF741F);
        brand.setGravity(Gravity.CENTER);
        heroCol.addView(brand, lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(10)));

        TextView tag = text(TAGS[0], 14, 0xFFD9CFC4, fRegular);
        tagView = tag;
        tag.setGravity(Gravity.CENTER);
        heroCol.addView(tag, lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(6)));

        hero.addView(heroCol, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        page.addView(hero, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // ----- sheet -----
        LinearLayout sheet = new LinearLayout(this);
        sheetView = sheet;
        sheet.setOrientation(LinearLayout.VERTICAL);
        float r = dp(32);
        GradientDrawable sheetBg = new GradientDrawable();
        sheetBg.setColor(CREAM);
        sheetBg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        sheet.setBackground(sheetBg);
        sheet.setPadding(dp(24), dp(28), dp(24), dp(20));

        // main mode
        modeMain = new LinearLayout(this);
        modeMain.setOrientation(LinearLayout.VERTICAL);

        TextView title = text("مسیرت از همین‌جا شروع می‌شه", 22, INK, fBold);
        modeMain.addView(title);
        TextView desc = text("با حساب Google وارد شو؛ برنامه‌ها و تکالیفت روی حسابت ذخیره می‌شن و روی هر گوشی با ورود برمی‌گردن.", 14, MUTED, fRegular);
        desc.setLineSpacing(0, 1.25f);
        modeMain.addView(desc, lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(6)));

        LinearLayout g = pill("ادامه با Google", R.drawable.ic_google_g, 0xFFFFFFFF, INK, LINE, 0x221C140F);
        googleBtn = g;
        g.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startGoogle(); }
        });
        modeMain.addView(g, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(56), dp(26)));

        LinearLayout m = pill("ادامه با ایمیل", R.drawable.ic_mail, INK, Color.WHITE, 0, 0x33FFFFFF);
        emailBtn = m;
        m.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showEmailMode(true); }
        });
        modeMain.addView(m, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(56), dp(12)));

        TextView trust = text("✓ بدون رمز عبور      ✓ ورود امن با Google", 12.5f, 0xFF2E7D32, fMedium);
        trust.setGravity(Gravity.CENTER);
        modeMain.addView(trust, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(18)));

        TextView foot = text("با ادامه دادن، قوانین استفاده و حریم خصوصی مسیر را می‌پذیری.", 12, MUTED, fRegular);
        foot.setGravity(Gravity.CENTER);
        modeMain.addView(foot, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(12)));

        sheet.addView(modeMain, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // email mode
        modeEmail = new LinearLayout(this);
        modeEmail.setOrientation(LinearLayout.VERTICAL);
        modeEmail.setVisibility(View.GONE);

        TextView back = text("‹  بازگشت", 14, CORAL, fMedium);
        back.setPadding(0, 0, 0, dp(10));
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showEmailMode(false); }
        });
        modeEmail.addView(back);
        modeEmail.addView(text("ورود با ایمیل", 22, INK, fBold));
        modeEmail.addView(text("ایمیلت رو بنویس تا لینک ورود برات بفرستیم؛ رمز عبور لازم نیست.", 14, MUTED, fRegular),
                lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(6)));

        emailInput = new EditText(this);
        emailInput.setHint("name@example.com");
        emailInput.setHintTextColor(0xFFB3A99F);
        emailInput.setTextColor(INK);
        emailInput.setTextSize(16);
        emailInput.setTypeface(fRegular);
        emailInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        emailInput.setSingleLine(true);
        emailInput.setImeOptions(EditorInfo.IME_ACTION_SEND);
        emailInput.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        emailInput.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        emailInput.setBackground(shape(0xFFFFFFFF, dp(18), LINE, dp(1)));
        emailInput.setPadding(dp(18), dp(14), dp(18), dp(14));
        emailInput.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int actionId, android.view.KeyEvent e) {
                if (actionId == EditorInfo.IME_ACTION_SEND) { sendEmailLink(); return true; }
                return false;
            }
        });
        modeEmail.addView(emailInput, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(56), dp(22)));

        LinearLayout s = pill("ارسال لینک ورود", 0, CORAL, Color.WHITE, 0, 0x33FFFFFF);
        sendBtn = s;
        s.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { sendEmailLink(); }
        });
        modeEmail.addView(s, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(56), dp(12)));

        sheet.addView(modeEmail, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // shared: progress + status
        progress = new ProgressBar(this);
        progress.setVisibility(View.GONE);
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(dp(28), dp(28));
        pl.topMargin = dp(16);
        pl.gravity = Gravity.CENTER_HORIZONTAL;
        sheet.addView(progress, pl);

        status = text("", 13, MUTED, fRegular);
        status.setGravity(Gravity.CENTER);
        status.setTextIsSelectable(true);
        status.setLineSpacing(0, 1.25f);
        sheet.addView(status, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(14)));

        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sp.topMargin = -dp(28);   // sheet overlaps the hero bottom
        page.addView(sheet, sp);

        scroll.addView(page, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(scroll);
        pressFx(googleBtn);
        pressFx(emailBtn);
        pressFx(sendBtn);
        playIntro();
    }

    private void showEmailMode(boolean on) {
        emailMode = on;
        modeMain.setVisibility(on ? View.GONE : View.VISIBLE);
        modeEmail.setVisibility(on ? View.VISIBLE : View.GONE);
        status.setText("");
        if (on) emailInput.requestFocus();
    }

    private void setBusy(boolean busy) {
        progress.setVisibility(busy ? View.VISIBLE : View.GONE);
        float a = busy ? 0.5f : 1f;
        View[] vs = {googleBtn, emailBtn, sendBtn};
        for (View v : vs) { v.setEnabled(!busy); v.setAlpha(a); }
    }

    private void showStatus(String msg, boolean error) {
        status.setTextColor(error ? 0xFFC0392B : 0xFF2E7D32);
        status.setText(msg);
    }


    // ---------------- motion ----------------
    private void pressFx(final View v) {
        v.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View view, MotionEvent e) {
                int a = e.getActionMasked();
                if (a == MotionEvent.ACTION_DOWN) view.animate().scaleX(0.97f).scaleY(0.97f).setDuration(90).start();
                else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL)
                    view.animate().scaleX(1f).scaleY(1f).setDuration(140).start();
                return false;   // keep normal click handling
            }
        });
    }

    private void playIntro() {
        float d = getResources().getDisplayMetrics().density;

        dinoView.setAlpha(0f);
        dinoView.setTranslationY(-46 * d);
        dinoView.setScaleX(0.8f);
        dinoView.setScaleY(0.8f);
        dinoView.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
                .setStartDelay(120).setDuration(900)
                .setInterpolator(new OvershootInterpolator(1.7f))
                .withEndAction(new Runnable() { @Override public void run() { startIdle(); } })
                .start();

        tagView.setAlpha(0f);
        tagView.setTranslationY(10 * d);
        tagView.animate().alpha(1f).translationY(0f).setStartDelay(600).setDuration(500).start();

        sheetView.setAlpha(0f);
        sheetView.setTranslationY(170 * d);
        sheetView.animate().alpha(1f).translationY(0f).setStartDelay(220).setDuration(700)
                .setInterpolator(new DecelerateInterpolator(2.2f)).start();

        View[] bs = {googleBtn, emailBtn};
        for (int i = 0; i < bs.length; i++) {
            bs[i].setAlpha(0f);
            bs[i].setTranslationY(26 * d);
            bs[i].animate().alpha(1f).translationY(0f).setStartDelay(560 + i * 120L).setDuration(460)
                    .setInterpolator(new DecelerateInterpolator(2f)).start();
        }
        handler.postDelayed(tagRotator, 3200);
    }

    private void startIdle() {
        float d = getResources().getDisplayMetrics().density;
        bobAnim = ObjectAnimator.ofFloat(dinoView, "translationY", 0f, -7 * d);
        bobAnim.setDuration(1500);
        bobAnim.setRepeatCount(ObjectAnimator.INFINITE);
        bobAnim.setRepeatMode(ObjectAnimator.REVERSE);
        bobAnim.setInterpolator(new AccelerateDecelerateInterpolator());
        bobAnim.start();
        tiltAnim = ObjectAnimator.ofFloat(dinoView, "rotation", -1.6f, 1.6f);
        tiltAnim.setDuration(2100);
        tiltAnim.setRepeatCount(ObjectAnimator.INFINITE);
        tiltAnim.setRepeatMode(ObjectAnimator.REVERSE);
        tiltAnim.setInterpolator(new AccelerateDecelerateInterpolator());
        tiltAnim.start();
    }

    private final Runnable tagRotator = new Runnable() {
        @Override public void run() {
            final float d = getResources().getDisplayMetrics().density;
            tagView.animate().alpha(0f).translationY(-6 * d).setDuration(220).withEndAction(new Runnable() {
                @Override public void run() {
                    tagIdx = (tagIdx + 1) % TAGS.length;
                    tagView.setText(TAGS[tagIdx]);
                    tagView.setTranslationY(8 * d);
                    tagView.animate().alpha(1f).translationY(0f).setDuration(260).start();
                }
            }).start();
            handler.postDelayed(this, 2800);
        }
    };

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (bobAnim != null) bobAnim.cancel();
        if (tiltAnim != null) tiltAnim.cancel();
        super.onDestroy();
    }

    // ---------------- Google ----------------
    private void startGoogle() {
        showStatus("", false);
        setBusy(true);
        // clear cached account so the picker always appears
        googleClient.signOut().addOnCompleteListener(this, new OnCompleteListener<Void>() {
            @Override public void onComplete(@NonNull Task<Void> t) {
                startActivityForResult(googleClient.getSignInIntent(), RC_GOOGLE);
            }
        });
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != RC_GOOGLE) return;
        Task<GoogleSignInAccount> task = GoogleSignIn.getSignedInAccountFromIntent(data);
        try {
            GoogleSignInAccount acc = task.getResult(ApiException.class);
            String idToken = acc.getIdToken();
            if (idToken == null) {
                setBusy(false);
                String m = "توکن Google دریافت نشد (idToken = null). Web Client ID و google-services.json را بررسی کن.";
                Log.e(TAG, m);
                showStatus(m, true);
                return;
            }
            AuthCredential cred = GoogleAuthProvider.getCredential(idToken, null);
            auth.signInWithCredential(cred).addOnCompleteListener(this, new OnCompleteListener<AuthResult>() {
                @Override public void onComplete(@NonNull Task<AuthResult> t) {
                    if (t.isSuccessful()) {
                        Log.i(TAG, "Firebase sign-in OK uid=" + auth.getCurrentUser().getUid());
                        goToApp();
                    } else {
                        setBusy(false);
                        Exception e = t.getException();
                        Log.e(TAG, "Firebase signInWithCredential failed", e);
                        showStatus("ورود به Firebase ناموفق بود:\n" + (e == null ? "unknown" : e.getMessage()), true);
                    }
                }
            });
        } catch (ApiException e) {
            setBusy(false);
            int code = e.getStatusCode();
            Log.e(TAG, "Google sign-in ApiException code=" + code + " msg=" + e.getMessage(), e);
            showStatus(describe(code) + "\n(code " + code + ")", code != 12501);
        }
    }

    private String describe(int code) {
        switch (code) {
            case 10:    return "DEVELOPER_ERROR: SHA-1 این APK در Firebase ثبت نشده، یا package/Web Client ID/google-services.json نادرست است.";
            case 12500: return "SIGN_IN_FAILED: ورود ناموفق بود. معمولاً به خاطر SHA-1 یا تنظیم OAuth consent screen است.";
            case 12501: return "ورود لغو شد.";
            case 12502: return "ورود دیگری در حال انجام است؛ چند ثانیه صبر کن و دوباره بزن.";
            case 7:     return "network_error: اتصال اینترنت را بررسی کن.";
            default:    return "sign_in_failed: خطای ورود با Google.";
        }
    }

    // ---------------- Email link ----------------
    private void sendEmailLink() {
        String email = emailInput.getText().toString().trim();
        if (email.length() < 5 || !email.contains("@")) {
            showStatus("ایمیل معتبر وارد کن.", true);
            return;
        }
        setBusy(true);
        ActionCodeSettings settings = ActionCodeSettings.newBuilder()
                .setUrl("https://" + LINK_DOMAIN + "/")
                .setHandleCodeInApp(true)
                .setAndroidPackageName("app.masir", true, null)
                .setLinkDomain(LINK_DOMAIN)
                .build();
        final String sent = email;
        auth.sendSignInLinkToEmail(email, settings).addOnCompleteListener(this, new OnCompleteListener<Void>() {
            @Override public void onComplete(@NonNull Task<Void> t) {
                setBusy(false);
                if (t.isSuccessful()) {
                    SharedPreferences sp = getSharedPreferences(PREF, MODE_PRIVATE);
                    sp.edit().putString(KEY_EMAIL, sent).apply();
                    showStatus("لینک ورود به " + sent + " ارسال شد. لینک را روی همین گوشی باز کن.", false);
                } else {
                    Exception e = t.getException();
                    Log.e(TAG, "sendSignInLinkToEmail failed", e);
                    showStatus("ارسال لینک ناموفق بود:\n" + (e == null ? "unknown" : e.getMessage()), true);
                }
            }
        });
    }

    private void handleEmailLink(Intent intent) {
        if (intent == null || intent.getData() == null) return;
        String link = intent.getData().toString();
        if (!auth.isSignInWithEmailLink(link)) return;
        String email = getSharedPreferences(PREF, MODE_PRIVATE).getString(KEY_EMAIL, null);
        if (email == null) {
            showEmailMode(true);
            showStatus("ایمیل این ورود ذخیره نشده؛ ایمیل را دوباره وارد کن و لینک تازه بفرست.", true);
            return;
        }
        setBusy(true);
        auth.signInWithEmailLink(email, link).addOnCompleteListener(this, new OnCompleteListener<AuthResult>() {
            @Override public void onComplete(@NonNull Task<AuthResult> t) {
                if (t.isSuccessful()) {
                    getSharedPreferences(PREF, MODE_PRIVATE).edit().remove(KEY_EMAIL).apply();
                    goToApp();
                } else {
                    setBusy(false);
                    Exception e = t.getException();
                    Log.e(TAG, "signInWithEmailLink failed", e);
                    showStatus("ورود با لینک ناموفق بود:\n" + (e == null ? "unknown" : e.getMessage()), true);
                }
            }
        });
    }

    private void goToApp() {
        startActivity(new Intent(this, MainActivity.class));
        finish();
    }
}
