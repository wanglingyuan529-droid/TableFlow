import { expect, test } from '@playwright/test'
import { randomUUID } from 'node:crypto'
import { join } from 'node:path'

test('真实 DeepSeek 草稿、课堂 C006 流程与经营统计', async ({ browser, page, request, baseURL }) => {
  test.skip(process.env.TABLEFLOW_E2E_CLOUD !== '1', '仅在已配置云端密钥的独立演示库运行。')
  const phoneContext = await browser.newContext({ viewport: { width: 360, height: 740 }, isMobile: true, hasTouch: true })
  const phone = await phoneContext.newPage()
  const screen = await page.context().newPage()
  const reset = () => request.post('/api/staff/demo/reset', {
    data: { confirm: 'RESET_DEMO', scenario: 'classroom' },
    headers: { 'Idempotency-Key': randomUUID() },
  })
  const screenshots = process.env.TABLEFLOW_E2E_SCREENSHOTS
  try {
    expect((await reset()).ok()).toBe(true)
    await Promise.all([page.goto('/'), screen.goto('/screen')])
    const config = await (await request.get('/api/public-config')).json()
    await phone.goto(config.customerUrl ?? `${baseURL}/customer`)
    for (let count = 0; count < 3; count++) {
      await phone.getByRole('button', { name: '增加一人' }).click()
    }
    await phone.getByRole('button', { name: '确认取号' }).click()
    await expect(phone.locator('.customer-pass-number')).toHaveText('C006')
    await page.locator('.queue-panel button').filter({ hasText: 'C006' }).click()
    await expect(page.locator('.recommendation').first()).toContainText('C01')
    await page.getByText('AI 迎宾助手', { exact: true }).click()
    const assistant = page.locator('.requirements-assistant')
    await assistant.getByRole('textbox').fill('我们一共五个人，推着婴儿车，最好靠窗。小朋友的椅子我们自己带了。')
    await assistant.getByRole('button', { name: '识别需求' }).click()
    await expect(assistant.getByRole('button', { name: '核对并修改需求' })).toBeVisible({ timeout: 14_000 })
    await assistant.getByRole('button', { name: '核对并修改需求' }).click()
    const dialog = page.getByRole('dialog')
    await dialog.getByText('位置偏好和备注').click()
    await expect(dialog.getByRole('textbox', { name: '备注（选填）' })).toHaveValue(/婴儿车/)
    await dialog.getByRole('button', { name: '保存需求' }).click()
    await expect(page.locator('.recommendation').first()).toContainText('C01')
    await page.getByRole('button', { name: /C02.*待清台/ }).click()
    await page.getByRole('button', { name: '完成清台' }).click()
    const result = page.locator('.recommendation').first()
    await expect(result).toContainText('C02')
    await result.click()
    if (screenshots) await page.screenshot({ path: join(screenshots, 'tableflow-classroom.png') })
    await page.getByRole('button', { name: '叫号', exact: true }).click()
    await expect(screen.locator('.callboard-number')).toHaveText('C006', { timeout: 2_000 })
    await expect(phone.getByRole('heading', { name: '请前往迎宾台' })).toBeVisible({ timeout: 2_000 })
    await page.getByRole('button', { name: '确认入座' }).click()
    await expect(phone.getByRole('heading', { name: '已入座 C02 桌' })).toBeVisible()
    await page.getByRole('button', { name: '登记离店' }).click()
    await page.getByRole('button', { name: '完成清台' }).click()
    await page.getByRole('link', { name: '经营统计' }).click()
    await expect(page.getByRole('heading', { name: '经营统计' })).toBeVisible()
    await expect(page.locator('.report-chart canvas')).toHaveCount(2)
    await expect(page.locator('.report-stats article').first()).toContainText('32 人')
    if (screenshots) await page.screenshot({ path: join(screenshots, 'tableflow-statistics.png'), fullPage: true })
  } finally {
    await reset()
    await phoneContext.close()
    await screen.close()
  }
})
