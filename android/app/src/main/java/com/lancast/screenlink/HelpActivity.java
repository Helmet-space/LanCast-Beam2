package com.lancast.screenlink;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;

/** In-app manual: quick start, iPhone steps, troubleshooting and FAQ. */
public final class HelpActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_help);

        View.OnClickListener closeListener = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        };
        findViewById(R.id.help_back_button).setOnClickListener(closeListener);
        findViewById(R.id.help_done_button).setOnClickListener(closeListener);
    }
}
