package com.ayan.canvasgrab.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 首次启动的合规声明页。
 *
 * 措辞参照豆老师那份「AI 生成水印设置」的官方说明，以及
 * 《人工智能生成合成内容标识办法》第九条、第十条原文。
 *
 * 这个页面的作用不是免责声明，而是把「标识义务随水印一起转移到使用者身上」
 * 这件事讲清楚——法规本来就是这么设计的，用户签的是自己的义务，不是替谁背锅。
 */
@Composable
fun LegalScreen(onAccept: () -> Unit, onDecline: () -> Unit) {
    var agreed by rememberSaveable { mutableStateOf(false) }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 16.dp)) {
            Text(
                text = "使用前须知",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "第一次打开需要确认下面几段内容，同意后不再弹出。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(14.dp))

            Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                H("一、本工具做什么")
                P("解析你粘贴的分享链接，把里面已经公开的图片、视频保存到本机。不需要登录，不读取你的账号，也不把内容上传到任何第三方服务器。")
                P("文件是从原平台的 CDN 直接取的，所以拿到的通常是不带平台叠加水印的原始版本。")

                H("二、关于「AI 生成」标识")
                P("水印这件事，法规写得很具体（《人工智能生成合成内容标识办法》，2025 年 9 月 1 日施行）：")
                Quote("第九条　用户申请服务提供者提供没有添加显式标识的生成合成内容的，服务提供者可以在通过用户协议明确用户的标识义务和使用责任后，提供不含显式标识的生成合成内容，并依法留存提供对象信息等相关日志不少于六个月。")
                Quote("第十条　用户使用网络信息内容传播服务发布生成合成内容的，应当主动声明并使用服务提供者提供的标识功能进行标识。任何组织和个人不得恶意删除、篡改、伪造、隐匿本办法规定的生成合成内容标识，不得为他人实施上述恶意行为提供工具或者服务，不得通过不正当标识手段损害他人合法权益。")

                P("豆老师官方的说明也是这个口径（摘自其「AI 生成水印设置」页面）：")
                Quote("经过你的申请，平台可以向用户提供未添加显式标识的 AI 生成合成内容。如你后续使用网络信息内容传播服务发布 AI 生成合成内容，请注意，你还需主动声明并使用传播平台提供的标识功能进行标识。你理解并承诺，如你未按照法律法规要求在 AI 生成合成内容上添加显式标识，导致公众混淆或者误认，因此所发生的后果和责任均由你自行承担。")

                P("换成一句话：拿掉水印这个动作，豆老师自己就提供了开关；但标识义务没有消失，它从平台转到了你身上。你把这个文件发到任何公开渠道时，需要自己声明它是 AI 生成的。")

                H("三、你承诺")
                Bullet("只处理你自己账号下生成的内容，或已取得权利人授权的内容；")
                Bullet("不把结果用于搬运、洗稿、冒充真人创作，或规避平台查重；")
                Bullet("再发布时自行履行第二部分说的标识义务；")
                Bullet("不把本工具用于商业用途。")

                H("四、免责")
                P("本工具按「现状」提供，不附带任何明示或默示担保。因使用本工具产生的一切后果，由使用者自行承担。")
                P("本项目为个人开源项目，与平台及其运营方、关联公司没有任何隶属、合作或授权关系。若权利人认为本项目侵权，可通过项目主页的 Issue 联系，核实后立即处理。")

                Spacer(Modifier.height(8.dp))
                Text(
                    text = "法条原文来自国家互联网信息办公室 2025 年 3 月 14 日发布的《人工智能生成合成内容标识办法》；引用的平台说明为公开页面文字，此处仅作事实转述。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
            }

            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = agreed, onCheckedChange = { agreed = it })
                Text(
                    text = "我已阅读并同意上述内容",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }
            Spacer(Modifier.height(4.dp))
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onDecline) { Text("不同意") }
                Spacer(Modifier.weight(1f))
                Button(onClick = onAccept, enabled = agreed) { Text("同意并继续") }
            }
        }
    }
}

@Composable
private fun H(text: String) {
    Spacer(Modifier.height(16.dp))
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onBackground,
    )
    Spacer(Modifier.height(6.dp))
}

@Composable
private fun P(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        lineHeight = 22.sp,
        color = MaterialTheme.colorScheme.onBackground,
    )
    Spacer(Modifier.height(8.dp))
}

/** 法条/官方原文：左边一条竖线 + 浅底色，跟自己的叙述区分开。 */
@Composable
private fun Quote(text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            // IntrinsicSize.Min 让竖线高度跟着文字走，不用估一个固定值
            .height(IntrinsicSize.Min)
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp)),
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .fillMaxHeight()
                .background(MaterialTheme.colorScheme.primary),
        )
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            style = MaterialTheme.typography.bodySmall,
            lineHeight = 20.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Bullet(text: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
        Text(
            text = "·",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            lineHeight = 22.sp,
            color = MaterialTheme.colorScheme.onBackground,
        )
    }
}
