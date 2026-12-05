# Optional local prototype relay. Deploy behind HTTPS, do not expose directly.
# pip install flask openai
# Set OPENAI_API_KEY, AGENT_RELAY_TOKEN, OPENAI_MODEL in server environment.
import os, hmac
from flask import Flask, request, jsonify
from openai import OpenAI
app = Flask(__name__)
@app.post('/plan')
def plan():
    token = os.environ.get('AGENT_RELAY_TOKEN', '')
    if not token or not hmac.compare_digest(request.headers.get('Authorization',''), 'Bearer '+token):
        return jsonify(error='unauthorized'), 401
    task = (request.get_json(silent=True) or {}).get('task','')
    if not isinstance(task,str) or not 0<len(task)<=1000:
        return jsonify(error='invalid task'),400
    result = OpenAI().responses.create(model=os.environ['OPENAI_MODEL'], instructions='Convert the user task into exactly ONE local command in Chinese: 打开 app-name, 点击 exact-label, 输入 text, 向上滑, 向下滑, 返回, 桌面, or 读取屏幕. Do not issue payment, sending, deletion, installation, permission, password, or authentication commands. If uncertain or multi-step return 读取屏幕. Return only a command, no markup.',input=task,store=False)
    return jsonify(command=result.output_text.strip()[:520])
if __name__=='__main__':
    app.run(host='127.0.0.1',port=8080)
